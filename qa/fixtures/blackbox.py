"""Exercise the installed non-debuggable product through its visible Android UI."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from traffic import Fixture
from wire import capture


class Device:
    def __init__(self, serial, output):
        if not serial.startswith("emulator-"):
            raise ValueError("This automated flow is for disposable Android SDK AVDs")
        self.serial = serial
        self.output = output
        dimensions = re.findall(r"(\d+)x(\d+)", self.adb("shell","wm","size"))
        self.w, self.h = map(int, dimensions[-1])
        self.actions = (output / "actions.log").open("w", buffering=1)

    def note(self, message):
        print(message, flush=True)
        self.actions.write(f"{time.time():.3f} {message}\n")

    def adb(self, *args, timeout=40):
        return subprocess.check_output(["adb","-s",self.serial,*map(str,args)],text=True,
                                       stderr=subprocess.STDOUT,timeout=timeout).strip()

    def tree(self):
        path = "/data/local/tmp/aibrowser-qa-window.xml"
        for _ in range(4):
            status = self.adb("shell","uiautomator","dump",path)
            if "dumped" in status:
                return ET.fromstring(self.adb("exec-out","cat",path))
            time.sleep(0.25)
        raise RuntimeError("Accessibility hierarchy unavailable")

    def tap(self, node):
        x,y,x2,y2 = map(int,re.findall(r"-?\d+",node.get("bounds","")))
        self.adb("shell","input","tap",(x+x2)//2,(y+y2)//2)
        time.sleep(0.35)

    def scroll(self, direction):
        x = str(int(self.w*.47))
        start,end = (.77,.32) if direction == "down" else (.34,.77)
        self.adb("shell","input","swipe",x,int(self.h*start),x,int(self.h*end),380)
        time.sleep(.2)

    @staticmethod
    def label(node):
        return (node.get("text","")+" "+node.get("content-desc","")).strip()

    def find(self, matcher, scroll=False):
        directions = ["down"]*9+["up"]*12 if scroll else [None]*3
        for move in directions:
            doc = self.tree()
            for node in doc.iter("node"):
                if node.get("enabled") != "false" and matcher(node):
                    return node
            if move: self.scroll(move)
            else: time.sleep(.4)
        labels = [self.label(n) for n in doc.iter("node") if self.label(n)]
        self.note("Visible labels: " + " | ".join(labels)[:1100])
        raise RuntimeError("Expected UI element missing")

    def click(self, word, scroll=False, exact=False):
        self.note("Tap " + word)
        matches = lambda n: self.label(n) == word if exact else word in self.label(n)
        node = self.find(matches,scroll)
        if node.get("bounds") == "[0,0][0,0]":
            # Compose may expose an empty text child with a visible clickable button parent.
            tree = self.tree()
            parents = {child: parent for parent in tree.iter() for child in parent}
            node = next((n for n in tree.iter("node") if matches(n)), None)
            while node is not None and (node.get("clickable") != "true" or node.get("bounds") == "[0,0][0,0]"):
                node = parents.get(node)
            if node is None:
                raise RuntimeError("No visible button for " + word)
        self.tap(node)

    def text(self, value):
        self.adb("shell","input","text",shlex.quote(value))
        time.sleep(.25)

    def hide_ime(self):
        if re.search(r"mInputShown=true|mIsInputViewShown=true",self.adb("shell","dumpsys","input_method")):
            self.adb("shell","input","keyevent","KEYCODE_BACK")
            time.sleep(.4)

    def field(self, word):
        def matches(n):
            if n.get("class") != "android.widget.EditText": return False
            return any(word in self.label(child) for child in n.iter("node"))
        self.tap(self.find(matches,True))

    def import_node(self, uri, choose=None):
        self.tap(self.find(lambda n: "打开导入" in self.label(n) or "打开代理管理" in self.label(n)))
        self.field("粘贴配置文本")
        self.adb("shell","input","keycombination","KEYCODE_CTRL_LEFT","KEYCODE_A")
        self.text(uri)
        self.hide_ime()
        self.click("导入文本",True,True)
        time.sleep(3)
        if choose:
            self.click(choose,True,True)
            time.sleep(3)
        self.adb("shell","input","keyevent","KEYCODE_BACK")
        time.sleep(1)

    def entry(self, name, url, rules=False):
        self.note("Tap visible 添加应用 FAB")
        doc = self.tree()
        labeled = [n for n in doc.iter("node") if self.label(n)=="添加应用"]
        if labeled:
            self.tap(labeled[-1])
        else:
            candidates=[]
            for n in doc.iter("node"):
                if n.get("clickable")!="true": continue
                x,y,right,bottom=map(int,re.findall(r"-?\d+",n.get("bounds")))
                if x > self.w*.5 and y > self.h*.7 and bottom > self.h*.83 and self.w*.2 < right-x < self.w*.41:
                    candidates.append(n)
            if len(candidates)!=1: raise RuntimeError("Cannot identify launcher add button")
            self.tap(candidates[0])
        self.field("应用名称")
        self.text(name)
        self.hide_ime()
        self.field("网站地址")
        self.text(url)
        self.hide_ime()
        if rules:
            self.click("按规则分流",True,True)
        self.click("保存并添加应用",True,True)
        time.sleep(.6)
        self.open_card(name)

    def focused(self):
        return next((line for line in self.adb("shell","dumpsys","window").splitlines()
                     if "mCurrentFocus=" in line), "")

    def cold_home(self):
        self.note("Cold launch existing QA configuration")
        self.adb("shell","am","force-stop","app.aibrowser")
        self.adb("shell","am","start","-W","-n","app.aibrowser/.MainActivity")
        time.sleep(2.5)

    def open_card(self, name):
        for attempt in range(4):
            card=self.find(lambda n: self.label(n).startswith(name+"，账号 Profile"),True)
            x,y,x2,y2=map(int,re.findall(r"-?\d+",card.get("bounds")))
            # A lazy grid can expose the last partial row underneath its floating Add button.
            # Move the card above the overlay before issuing the tap.
            if y2 > self.h * .80:
                self.scroll("down")
                card = self.find(lambda n: self.label(n).startswith(name+"，账号 Profile"), True)
                x,y,x2,y2 = map(int,re.findall(r"-?\d+",card.get("bounds")))
            self.adb("shell","input","tap",x+(x2-x)//5,y+(y2-y)//3)
            time.sleep(1.1)
            if "permissioncontroller" in self.focused():
                self.tap(self.find(lambda n: n.get("resource-id", "").endswith(":id/permission_allow_button")))
            if "BrowserActivity" in self.focused():
                self.note("BrowserActivity opened " + name)
                return
            labels=[self.label(n) for n in self.tree().iter("node") if self.label(n)]
            self.note("Card launch pending " + " | ".join(labels)[-480:])
            if attempt==2: self.cold_home()
        raise RuntimeError("BrowserActivity did not open "+name)

    def return_home(self):
        if "BrowserActivity" in self.focused():
            self.click("浏览器菜单")
            self.click("关闭", exact=True)
        time.sleep(1)
        if "MainActivity" not in self.focused(): self.cold_home()

    def control(self, lab):
        # Anonymous TCP/UDP controls from the unrestricted guest shell, labeled separately.
        nonce = lab.run
        msg=f"GET /{nonce}/control/direct HTTP/1.0\\r\\nHost: control\\r\\n\\r\\n"
        command=f"printf {shlex.quote(msg)} | toybox nc -w 3 10.0.2.2 {lab.http}"
        tcp=self.adb("shell",command)
        self.note("Unrestricted guest HTTP control status "+tcp.splitlines()[0])
        udp = f"printf {nonce} | toybox nc -u -w 1 10.0.2.2 {lab.udp.getsockname()[1]}"
        try: self.adb("shell", "ping", "-c", "1", "-W", "1", "control-"+nonce+".aibrowser.invalid",timeout=8)
        except (subprocess.CalledProcessError,subprocess.TimeoutExpired): pass
        try: self.adb("shell",udp,timeout=4)
        except (subprocess.CalledProcessError,subprocess.TimeoutExpired): pass


def wait_request(lab, mode, resource, timeout=38):
    deadline = time.monotonic()+timeout
    while time.monotonic()<deadline:
        if any(e.get("mode")==mode and e.get("resource")==resource for e in lab.events):
            return True
        time.sleep(.2)
    return False


def run(args):
    output=Path(args.output); output.mkdir(parents=True,exist_ok=True)
    if (output/"actions.log").exists():
        raise ValueError("Choose a fresh results directory")
    d=Device(args.serial,output)
    if args.apk:
        with open(args.apk,"rb") as f:
            sha=hashlib.sha256()
            for chunk in iter(lambda:f.read(1048576),b""): sha.update(chunk)
        if sha.hexdigest()!=args.sha256:
            raise RuntimeError("APK SHA-256 changed")
        d.note(d.adb("install","-r",args.apk,timeout=120))
    installed=d.adb("shell","pm","path","app.aibrowser").splitlines()[0].removeprefix("package:")
    installed_sha=d.adb("shell","sha256sum",installed).split()[0]
    flags=[v.strip() for v in d.adb("shell","dumpsys","package","app.aibrowser").splitlines() if "pkgFlags=[" in v]
    assert flags and all("DEBUGGABLE" not in v for v in flags)
    if args.sha256 and installed_sha!=args.sha256:raise RuntimeError("Installed APK SHA-256 mismatch")
    d.note(f"installed={installed_sha} fingerprint={d.adb('shell','getprop','ro.build.fingerprint')} flags={flags}")
    with Fixture(output, args.public_sites, node_port=args.reuse_node_port) as lab:
        try:
            lab.control()
            with capture(d,lab,"control",args.capture):
                d.control(lab)
            d.cold_home()
            if args.custom:
                label = "QA-"+lab.run+"-B"
                config = {"remarks":label,"outbounds":[
                    {"tag":"proxy","protocol":"socks","settings":{"servers":[{"address":"10.0.2.2","port":lab.nodes["B"]}]}},
                    {"tag":"direct","protocol":"freedom","settings":{}},
                    {"tag":"block","protocol":"blackhole","settings":{}}],
                    "routing":{"domainStrategy":"AsIs","rules":[
                        {"type":"field","domain":["full:"+lab.blockhost],"outboundTag":"block"},
                        {"type":"field","ip":["10.0.2.2/32"],"outboundTag":"direct"},
                        {"type":"field","domain":["full:"+lab.host],"outboundTag":"proxy"}]}}
                d.import_node(json.dumps(config,separators=(",",":")),choose=label)
            elif not args.reuse_node_port:
                d.import_node(f"socks://10.0.2.2:{lab.nodes['A']}#QA-{lab.run}",choose="QA-"+lab.run)
            deadline=time.monotonic()+25
            while time.monotonic()<deadline:
                labels = [d.label(n) for n in d.tree().iter("node")]
                if any("代理状态" in s and "就绪" in s for s in labels): break
                time.sleep(.4)
            d.note("Home after import: "+" | ".join(s for s in labels if s)[:650])
            for mode in args.modes.split(","):
                if mode not in ("full","rules","local","repeat"): raise ValueError("Unexpected mode")
                host=lab.localhost if mode=="local" else lab.host
                if mode=="rules" and not args.custom:
                    host="10.0.2.2:"+str(lab.http)
                d.note("Open mode "+mode)
                with capture(d,lab,mode,args.capture):
                    d.entry("QA-"+mode+"-"+lab.run,f"http://{host}/{lab.run}/{mode}/page",mode=="rules")
                    if not wait_request(lab,mode,"page"):
                        d.note("Page unavailable "+mode)
                        doc=d.tree()
                        d.note("Browser UI "+" | ".join(d.label(n) for n in doc.iter("node") if d.label(n))[:750])
                        if mode=="full": raise RuntimeError("Initial FULL document did not reach fixture")
                    else:
                        wait_request(lab,mode,"ws-open",8)
                        time.sleep(2)
                    if mode=="repeat":
                        if not wait_request(lab,mode,"pulse",7): raise RuntimeError("Missing pre-cut pulse")
                        endpoint="B" if args.custom else "A"
                        lab.cut_node(endpoint)
                        time.sleep(6)
                        lab.resume_node(endpoint)
                        time.sleep(4)
                    d.return_home()
            if args.public_sites:
                for name,host in (("GPT","chatgpt.com"),("Gemini","gemini.google.com")):
                    d.cold_home()
                    d.open_card(name)
                    time.sleep(12)
                    doc=d.tree()
                    labels=[d.label(n).lower() for n in doc.iter("node") if d.label(n)]
                    flags={phrase:any(phrase in label for label in labels) for phrase in (
                        "chatgpt", "gemini", "just a moment", "sign in", "无法", "error", "blocked")}
                    d.note("Public UI "+host+" "+json.dumps(flags))
                    # No consent, credential entry or external identity interaction.
                    d.return_home()
        finally:
            names=[e for e in lab.events if e.get("event")=="http"]
            summary={m: sorted({e["resource"]+"@"+e["ingress"] for e in names if e["mode"]==m})
                     for m in ("control","full","rules","local","repeat")}
            (output/"summary.json").write_text(json.dumps(summary,indent=2)+"\n")
            d.note("HTTP resources: "+json.dumps(summary))
    return 0


if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--serial",required=True)
    p.add_argument("--output",required=True)
    p.add_argument("--sha256",required=True)
    p.add_argument("--capture",action="store_true",help="Measure the SDK AVD gateway, retaining fixture SYNs only")
    p.add_argument("--apk")
    p.add_argument("--modes",default="full,rules,local")
    p.add_argument("--reuse-node-port",type=int,default=0,
                   help="Use the previously imported synthetic node on this QA AVD")
    p.add_argument("--custom",action="store_true",help="Import explicit proxy/direct/block rules through product UI and switch to controlled node B")
    p.add_argument("--public-sites",action="store_true")
    sys.exit(run(p.parse_args()))
