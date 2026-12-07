"""Collect per-stage AVD gateway counts. Retain only fixture TCP SYN packets."""
from contextlib import ExitStack, contextmanager
import json
from pathlib import Path
import subprocess
import tempfile
import uuid


def packets(path, expression):
    result = subprocess.run(["tcpdump","-nn","-tt","-r",str(path),expression],
                            capture_output=True,text=True,check=True)
    return result.stdout.splitlines()


@contextmanager
def capture(device, fixture, stage, enabled):
    if not enabled:
        yield
        return
    with tempfile.TemporaryDirectory(prefix="aibrowser-wire-") as tmp, ExitStack() as cleanup:
        raw = Path(tmp) / "wire.pcap"
        response = device.adb("emu","network","capture","start",raw)
        if "must be a bare filename" in response:
            directory = Path(device.adb("emu","avd","path").splitlines()[0])
            if not directory.is_absolute() or not directory.is_dir():
                raise RuntimeError("Cannot locate the selected AVD content directory")
            raw = directory / "console_out" / ("aibrowser-" + uuid.uuid4().hex + ".pcap")
            cleanup.callback(raw.unlink, missing_ok=True)
            response = device.adb("emu","network","capture","start",raw.name)
        if "OK" not in response or "KO:" in response:
            raise RuntimeError("SDK network capture unavailable " + response)
        try:
            yield
        finally:
            stopped = device.adb("emu","network","capture","stop")
            if "OK" not in stopped:
                raise RuntimeError("SDK network capture did not stop")
            ports = {"node_A":fixture.nodes["A"], "node_B":fixture.nodes["B"],
                     "direct_sentinel":fixture.http}
            prefix = "dst host 10.0.2.2 and tcp[tcpflags] & (tcp-syn|tcp-ack) == tcp-syn"
            counts = {name:len(packets(raw,prefix+f" and tcp dst port {port}")) for name,port in ports.items()}
            dns = packets(raw,"udp port 53 or tcp port 53 or udp port 5353")
            counts.update({
                "udp_sentinel":len(packets(raw, f"udp and dst host 10.0.2.2 and dst port {fixture.udp.getsockname()[1]}")),
                "clear_dns_packets_all_uids":len(dns),
                "clear_dns_lines_with_run_id":sum(fixture.run.lower() in line.lower() for line in dns),
                "ipv6_packets_all_uids":len(packets(raw, "ip6")),
                "dot_packets_all_uids":len(packets(raw, "tcp port 853")),
                "udp443_packets_all_uids":len(packets(raw, "udp port 443")),
            })
            safe = device.output / (stage+"-fixture-syn.pcap")
            selected = " or ".join(f"tcp dst port {p}" for p in ports.values())
            subprocess.run(["tcpdump","-nn","-r",str(raw),"-w",str(safe),prefix+" and ("+selected+")"],
                           check=True,capture_output=True)
            (device.output / (stage+"-wire.json")).write_text(json.dumps(counts,indent=2)+"\n")
            device.note("AVD wire "+stage+" "+json.dumps(counts))
