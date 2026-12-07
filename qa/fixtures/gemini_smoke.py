"""Check the public logged-out Gemini page through a closed, local test node."""
import argparse
import json
from pathlib import Path
import subprocess
import time

from blackbox import Device
from traffic import Fixture

# Actual first-party resources referenced by the public landing page. Only TCP/443 is relayed.
HOSTS = {"gemini.google.com", "accounts.google.com", "www.google.com", "www.gstatic.com",
         "ssl.gstatic.com", "gemini.gstatic.com", "fonts.gstatic.com", "fonts.googleapis.com",
         "lh3.googleusercontent.com", "www.googletagmanager.com", "ogs.google.com"}
CONTENT = ("sign in", "sign up", "登录", "登入", "try gemini", "试用 gemini", "体验 gemini",
           "chat with", "google ai", "meet gemini", "get started", "talk to gemini",
           "terms", "privacy", "隐私", "where should we start", "ask gemini")

def run(serial, out, port, provision):
    out.mkdir(parents=True, exist_ok=False)
    device = Device(serial, out)
    with Fixture(out, public=True, public_hosts=HOSTS, node_port=port) as fixture:
        device.cold_home()
        if provision:
            device.import_node(f"socks://10.0.2.2:{port}#Gemini-render-QA", choose="Gemini-render-QA")
        device.open_card("Gemini")
        start = time.monotonic()
        markers = []
        while time.monotonic() - start < 55:
            tree = device.tree()
            labels = [device.label(n).lower() for n in tree.iter("node")]
            markers = sorted({m for m in CONTENT if any(m in text for text in labels)})
            if len(markers) >= 2: break
            time.sleep(1)
        seconds = round(time.monotonic() - start, 1)
        (out/"gemini.png").write_bytes(subprocess.check_output(["adb","-s",serial,"exec-out","screencap","-p"]))
        evidence = {"elapsed_seconds_after_open":seconds, "visible_site_markers":markers,
                    "relay_hosts":sorted({e["host"] for e in fixture.events if e.get("event")=="socks-connect" and e["host"] in HOSTS})}
        (out/"page.json").write_text(json.dumps(evidence,ensure_ascii=False,indent=2))
        device.note(str(evidence))
        device.return_home()
        if len(markers) < 2 or "gemini.google.com" not in evidence["relay_hosts"]:
            raise RuntimeError("Gemini public page and selected relay were not both verified; inspect screenshot.")
if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--serial",required=True)
    p.add_argument("--output",type=Path,required=True)
    p.add_argument("--port",type=int,required=True)
    p.add_argument("--provision",action="store_true")
    args=p.parse_args()
    run(args.serial,args.output,args.port,args.provision)
