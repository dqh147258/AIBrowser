"""Check dialogs, select, keyboard and an authenticated browser-path download on an SDK AVD."""
import argparse
import json
import re
import time
from pathlib import Path
from http.server import BaseHTTPRequestHandler
from urllib.parse import unquote

from blackbox import Device
from traffic import Fixture

PAGE = b"""<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{font:20px sans-serif}button,select,a{display:block;margin:16px;padding:12px}
textarea{position:fixed;bottom:0;left:5%;width:90%;height:50px}</style>
<button onclick="if(confirm('QA confirmation'))this.textContent='Confirmed'">QA Confirm</button>
<button onclick="this.textContent=prompt('QA text','Sample') || 'Cancelled'">QA Text</button>
<select aria-label="QA Select" onchange="document.querySelector('output').value=this.value">
<option>First</option><optgroup label="QA Group"><option disabled>Disabled</option><option>Second</option></optgroup></select>
<output></output><a href="/export" download>QA Download</a><textarea aria-label="QA Input"></textarea>
<script>
function measure() {
    const points = Array.from(document.querySelectorAll('button,select,a'), el => {
        const r = el.getBoundingClientRect();
        return [(r.x + r.width/2)/innerWidth, (r.y + r.height/2)/innerWidth];
    });
    fetch('/bounds?' + encodeURIComponent(JSON.stringify(points))).catch(() => {});
}
addEventListener('load',measure); new ResizeObserver(measure).observe(document.body);
addEventListener('change',()=>requestAnimationFrame(measure)); addEventListener('resize',measure);
</script>"""

class ControlsSite(Fixture):
    def respond(self, conn, ingress):
        lab = self
        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_): pass
            def do_GET(self):
                if self.path.startswith("/bounds?"):
                    lab.points = json.loads(unquote(self.path.partition("?")[2]))
                    self.send_response(204)
                    self.end_headers()
                    return
                lab.record("controls", ingress=ingress, path=self.path)
                data = PAGE
                mime = "text/html; charset=utf-8"
                export = self.path == "/export"
                if export:
                    if self.headers.get("Cookie") != "qa=export":
                        self.send_error(403)
                        return
                    data = lab.run.encode()
                    mime = "application/octet-stream"
                self.send_response(200)
                self.send_header("Content-Type", mime)
                self.send_header("Cache-Control", "no-store")
                self.send_header("Content-Length", str(len(data)))
                if export:
                    self.send_header("Content-Disposition", f'attachment; filename="AIBrowser-{lab.run}.txt"')
                else:
                    self.send_header("Set-Cookie", "qa=export; HttpOnly; Path=/")
                self.end_headers()
                self.wfile.write(data)
        Handler(conn, ("127.0.0.1", 0), None)

def run(serial, path):
    path.mkdir(exist_ok=False, parents=True)
    device = Device(serial, path)
    with ControlsSite(path) as lab:
        device.cold_home()
        node = "Controls-" + lab.run
        device.import_node(f"socks://10.0.2.2:{lab.nodes['A']}#{node}", choose=node)
        device.entry("Controls-" + lab.run, f"http://{lab.host}/start")
        # The controlled page reports hit points in CSS viewport units. Native dialog targets
        # use Android accessibility; virtual Gecko node screen offsets vary after IME changes.
        source = device.adb("shell", "dumpsys", "window", "displays")
        top = int(re.search(r"type=ITYPE_STATUS_BAR frame=\[0,0\]\[\d+,(\d+)\] visible=true", source).group(1))
        def click_web(label):
            device.find(lambda n: label in device.label(n))
            index = ["QA Confirm","QA Text","QA Select","QA Download"].index(label)
            x, y = lab.points[index]
            device.adb("shell","input","tap",round(x*device.w),round(top+y*device.w))
            device.note("Tapped webpage " + label)
        click_web("QA Confirm")
        device.click("确定", exact=True)
        device.find(lambda n: device.label(n) == "Confirmed")
        click_web("QA Text")
        device.click("确定", exact=True)
        device.find(lambda n: device.label(n) == "Sample")
        click_web("QA Select")
        device.click("Second")
        device.find(lambda n: "Second" in device.label(n))
        click_web("QA Download")
        device.click("保存", exact=True)
        name = "/sdcard/Download/AIBrowser-" + lab.run + ".txt"
        try:
            for _ in range(16):
                if device.adb("shell","test","-s",name,"&&","echo","ready","||","true") == "ready": break
                time.sleep(.35)
            assert device.adb("shell","cat",name) == lab.run
            assert [e["ingress"] for e in lab.events if e.get("path")=="/export"] == ["A"]
            device.note("Confirmed, text, select and one proxied download with session cookie passed")
        finally:
            device.adb("shell","rm","-f",name)

if __name__ == "__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--serial", required=True)
    p.add_argument("--output", type=Path, required=True)
    args=p.parse_args()
    run(args.serial,args.output)
