"""Check dialogs, select, keyboard and an authenticated browser-path download on an SDK AVD."""
import argparse
import base64
import hashlib
import json
import re
import time
import threading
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
<button onclick="document.querySelector('#upload').click()">QA Upload</button>
<button onclick="document.querySelector('#photo').click()">QA Photo</button>
<input hidden type="file" accept="image/png" id="photo" onchange="upload(this.files)">
<input hidden type="file" multiple id="upload" onchange="upload(this.files)">
<script>
async function upload(files) {
    for (const file of files) {
        await fetch('/upload/' + encodeURIComponent(file.name), {method:'POST',body:file});
    }
}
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
            def do_POST(self):
                if self.path.endswith(".txt"):
                    lab.upload_started.set()
                    if not lab.finish_upload.wait(45): return
                data = self.rfile.read(int(self.headers["Content-Length"]))
                lab.record("upload", ingress=ingress, path=unquote(self.path),
                           digest=hashlib.sha256(data).hexdigest(), cookie=self.headers.get("Cookie"),
                           mime=self.headers.get("Content-Type"))
                self.send_response(204)
                self.end_headers()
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
                    data = lab.payload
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
                if export:
                    self.wfile.write(data[:65536])
                    self.wfile.flush()
                    if not lab.finish_download.wait(90): return
                    data = data[65536:]
                self.wfile.write(data)
        Handler(conn, ("127.0.0.1", 0), None)

def run(serial, path):
    path.mkdir(exist_ok=False, parents=True)
    device = Device(serial, path)
    with ControlsSite(path) as lab:
        lab.payload = lab.run.encode() * (512 * 1024)
        expected_hash = hashlib.sha256(lab.payload).hexdigest()
        lab.finish_download = threading.Event()
        lab.upload_started = threading.Event()
        lab.finish_upload = threading.Event()
        device.cold_home()
        def foreground():
            device.adb("shell", "am", "start", "-a", "android.intent.action.MAIN",
                       "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", "app.aibrowser/.MainActivity")
        def background():
            device.adb("shell", "input", "keyevent", "KEYCODE_HOME")
            time.sleep(1)
            assert "BrowserActivity" not in device.focused()
            services = device.adb("shell", "dumpsys", "activity", "services", "app.aibrowser/.browser.BrowserSessionService")
            assert "isForeground=true" in services
        node = "Controls-" + lab.run
        device.import_node(f"socks://10.0.2.2:{lab.nodes['A']}#{node}", choose=node)
        device.entry("Controls-" + lab.run, f"http://{lab.host}/start")
        # The controlled page reports hit points in CSS viewport units. Native dialog targets
        # use Android accessibility; virtual Gecko node screen offsets vary after IME changes.
        source = device.adb("shell", "dumpsys", "window", "displays")
        top = int(re.search(r"type=ITYPE_STATUS_BAR frame=\[0,0\]\[\d+,(\d+)\] visible=true", source).group(1))
        def click_web(label):
            device.find(lambda n: label in device.label(n))
            index = ["QA Confirm","QA Text","QA Select","QA Download","QA Upload","QA Photo"].index(label)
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
        folder = "AIBrowser-" + lab.run
        filename = folder + ".txt"
        directory = "/sdcard/Documents/" + folder
        device.adb("shell", "mkdir", "-p", directory)
        photo = folder + ".png"
        photo_path = "/sdcard/Pictures/" + photo
        png = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aHs0AAAAASUVORK5CYII=")
        (path / photo).write_bytes(png)
        device.adb("push", path / photo, photo_path)
        device.adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://" + photo_path)

        # DocumentsUI remembers locations independently for tree grants and file selections.
        def choose_folder():
            labels = {device.label(n) for n in device.tree().iter("node")}
            if folder in labels and any(n.get("resource-id", "").endswith(":id/breadcrumb_text") and
                                        device.label(n) == folder for n in device.tree().iter("node")):
                return
            if folder not in labels:
                if "Documents" not in labels:
                    device.tap(device.find(lambda n: device.label(n) in ("Show roots", "显示根目录", "显示位置")))
                    device.tap(device.find(lambda n: n.get("resource-id", "").endswith(":id/title")
                                           and ("sdk_gphone" in device.label(n) or "internal storage" in device.label(n).lower())))
                device.click("Documents", exact=True)
            device.click(folder, exact=True)

        def authorize_folder():
            select = device.find(lambda n: device.label(n).lower() in ("use this folder", "使用此文件夹"))
            if select.get("bounds") == "[0,0][0,0]":
                device.adb("shell", "input", "tap", device.w // 2, round(device.h * .94))
            else:
                device.tap(select)
            device.tap(device.find(lambda n: device.label(n).lower() in ("allow", "允许")))

        try:
            click_web("QA Download")
            choose_folder()
            background()
            device.adb("shell", "cmd", "statusbar", "expand-notifications")
            device.click("浏览器正在运行")
            device.find(lambda n: n.get("resource-id", "").endswith(":id/breadcrumb_text")
                        and device.label(n) == folder)
            device.note("Session notification restored the open directory picker at the selected folder")
            authorize_folder()
            for _ in range(24):
                if device.adb("shell","test","-s",directory+"/"+filename,"&&","echo","ready","||","true") == "ready": break
                time.sleep(.35)
            background()
            lab.finish_download.set()
            for _ in range(50):
                if device.adb("shell","stat","-c","%s",directory+"/"+filename) == str(len(lab.payload)): break
                time.sleep(.3)
            assert device.adb("shell", "sha256sum", directory+"/"+filename).split()[0] == expected_hash
            foreground()
            assert [e["ingress"] for e in lab.events if e.get("path")=="/export"] == ["A"]

            click_web("QA Upload")
            device.click("系统文件", exact=True)
            if not any(device.label(n) == filename for n in device.tree().iter("node")):
                choose_folder()
            device.click(filename, exact=True)
            assert lab.upload_started.wait(15)
            background()
            lab.finish_upload.set()
            for _ in range(30):
                if any(e.get("path") == "/upload/" + filename for e in lab.events): break
                time.sleep(.3)
            uploads = [e for e in lab.events if e.get("path") == "/upload/" + filename]
            assert len(uploads) == 1 and uploads[0]["ingress"] == "A" and uploads[0]["cookie"] == "qa=export"
            assert uploads[0]["digest"] == expected_hash
            foreground()
            device.note("Saved to selected SAF directory and uploaded identical bytes via authenticated proxy")

            click_web("QA Photo")
            device.click("照片和视频", exact=True)
            thumbnail = device.find(lambda n: n.get("resource-id", "").endswith((":id/icon_thumbnail", ":id/thumbnail")))
            device.tap(thumbnail)
            photo_hash = hashlib.sha256(png).hexdigest()
            for _ in range(30):
                if any(e.get("digest") == photo_hash for e in lab.events): break
                time.sleep(.3)
            photos = [e for e in lab.events if e.get("digest") == photo_hash]
            assert len(photos) == 1 and photos[0]["ingress"] == "A" and photos[0]["cookie"] == "qa=export"
            assert photos[0]["mime"] == "image/png"
            device.note("Uploaded the system photo picker's selected PNG with its original MIME type")

            click_web("QA Upload")
            device.click("使用文件管理器选择", exact=True)
            handler = device.find(lambda n: "documentsui" in n.get("package", "") or device.label(n) == "Files")
            if "documentsui" not in handler.get("package", ""):
                device.tap(handler)
                device.find(lambda n: "documentsui" in n.get("package", ""))
            extra_name = "second-" + filename
            device.adb("shell", "cp", directory + "/" + filename, directory + "/" + extra_name)
            choose_folder()
            first = device.find(lambda n: device.label(n) == filename)
            x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", first.get("bounds")))
            x, y = (x1+x2)//2, (y1+y2)//2
            device.adb("shell", "input", "swipe", x, y, x, y, 700)
            device.click(extra_name, exact=True)
            device.tap(device.find(lambda n: device.label(n).lower() in ("open", "select", "打开", "选择")))
            for _ in range(30):
                if any(e.get("path") == "/upload/" + extra_name for e in lab.events): break
                time.sleep(.3)
            multi = [e for e in lab.events if e.get("path") in ("/upload/"+filename, "/upload/"+extra_name)]
            assert len(multi) == 3 and all(e["digest"] == uploads[0]["digest"] and e["ingress"] == "A" for e in multi)
            device.note("Selected and uploaded two files using the file manager")

            pid = device.adb("shell", "pidof", "app.aibrowser:browser")
            device.adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)
            assert "BrowserActivity" not in device.focused()
            assert pid == device.adb("shell", "pidof", "app.aibrowser:browser")
            foreground()
            saved_files = device.adb("shell", "ls", "-a", directory)
            lab.finish_download.clear()
            click_web("QA Download")
            choose_folder()
            authorize_folder()
            for _ in range(30):
                if device.adb("shell", "ls", "-a", directory) != saved_files: break
                time.sleep(.3)
            assert device.adb("shell", "ls", "-a", directory) != saved_files
            device.click("浏览器菜单")
            device.click("关闭", exact=True)
            for _ in range(30):
                if device.adb("shell","pidof","app.aibrowser:browser","||","true") != pid: break
                time.sleep(.3)
            assert device.adb("shell","pidof","app.aibrowser:browser","||","true") != pid
            assert "MainActivity" in device.focused()
            for _ in range(30):
                if device.adb("shell", "ls", "-a", directory) == saved_files: break
                time.sleep(.3)
            assert device.adb("shell", "ls", "-a", directory) == saved_files
            device.note("Root Back kept the process and explicit Close removed the unfinished download")
        finally:
            lab.finish_download.set()
            device.adb("shell","rm","-f",directory+"/"+filename,directory+"/second-"+filename,photo_path)
            device.adb("shell","rmdir",directory)

if __name__ == "__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--serial", required=True)
    p.add_argument("--output", type=Path, required=True)
    args=p.parse_args()
    run(args.serial,args.output)
