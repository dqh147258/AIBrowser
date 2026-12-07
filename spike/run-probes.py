#!/usr/bin/env python3
"""Run the two local non-debuggable fixtures. Writes only their tagged, synthetic logs."""
import argparse
import hashlib
import pathlib
import subprocess
import time
import uuid

root = pathlib.Path(__file__).resolve().parent
args = argparse.ArgumentParser()
args.add_argument("serial")
args.add_argument("--output", type=pathlib.Path, required=True)
arg = args.parse_args()
arg.output.mkdir(parents=True, exist_ok=True)


def adb(*parts):
    return subprocess.check_output(["adb", "-s", arg.serial, *map(str, parts)],
                                   text=True, stderr=subprocess.STDOUT, timeout=120).strip()


def sha(path):
    with path.open("rb") as source:
        digest = hashlib.sha256()
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
        return digest.hexdigest()


def collect(package, name, component, expected, extra=()):
    adb("shell", "am", "force-stop", package)
    marker = uuid.uuid4().hex
    adb("shell", "log", "-t", "AIBrowserProbeRun", marker)
    start = adb("shell", "am", "start", "-W", "-n", f"{package}/{component}", *extra)
    deadline = time.monotonic() + 48
    while True:
        output = adb("logcat", "-d", "-v", "threadtime", "-s", "AIBrowserProbeRun:I",
                     "AIBrowserFence:I", "AIBrowserGecko:I", "GeckoRuntime:I")
        lines = output.partition(marker)[2].strip()
        if expected in lines or time.monotonic() >= deadline:
            break
        time.sleep(0.5)
    (arg.output / f"{name}.log").write_text(start + "\n" + lines + "\n")
    adb("shell", "am", "force-stop", package)
    ok = expected in lines and "socketFence=false" not in lines
    if name.startswith("gecko-") and expected.startswith("PASS_"):
        ok &= all(token in lines for token in ("request=/probe peerPid=", "request=/token peerPid=",
                                                "embeddedGeckoBuildId=20261130185826"))
    if name == "gecko-isolated":
        ok &= "isolated=true" in lines
    if expected.startswith("BLOCKED_"):
        ok &= "SOCKS5 domain=" not in lines and "PASS_" not in lines
    if expected == "BLOCKED_CONFIG_PRECHECK":
        ok &= "Adding debug configuration" not in lines
    print(name, "PASS" if ok else "MISSING", expected, flush=True)
    return ok


supported = True
metadata = [f"{p}={adb('shell', 'getprop', p)}" for p in (
    "ro.build.fingerprint", "ro.build.version.sdk", "ro.product.cpu.abi",
    "ro.build.type", "ro.build.tags", "ro.debuggable")]
metadata.append("selinux=" + adb("shell", "getenforce"))
for mode in ("release", "qa"):
    suffix = ".qa" if mode == "qa" else ""
    for experiment in ("kernel", "gecko"):
        if experiment == "kernel":
            apk = root / f"app/build/outputs/apk/{mode}/app-{mode}.apk"
            package = "app.aibrowser.spike" + suffix
            component = "app.aibrowser.spike.Launcher"
        else:
            apk = root / f"gecko/build/outputs/apk/{mode}/LocalGeckoProbe-{mode}.apk"
            package = "app.aibrowser.localgecko" + suffix
            component = "app.aibrowser.localgecko.LocalProbe"
        adb("install", "-r", apk)
        metadata.append(f"{apk.name} sha256={sha(apk)} bytes={apk.stat().st_size}")
        dumpsys = adb("shell", "dumpsys", "package", package)
        flags = [line.strip() for line in dumpsys.splitlines() if "pkgFlags=[" in line]
        if not flags or any("DEBUGGABLE" in line for line in flags):
            raise RuntimeError(f"{package} lacks a verified non-debuggable package flag")
        metadata.extend(flags)
        expected = "socketProbesPassed=true" if experiment == "kernel" else "PASS_LOCAL_SOCKS_REMOTE_DNS_TITLE"
        supported &= collect(package, f"{experiment}-{mode}", component, expected)
        if experiment == "gecko" and mode == "qa":
            for fixture, expected in (("isolated", "PASS_LOCAL_SOCKS_REMOTE_DNS_TITLE"),
                                      ("rtcControl", "PASS_RTC_EXPOSED_CONTROL")):
                supported &= collect(package, f"{experiment}-{fixture}", component, expected,
                                     ("--es", "fixture", fixture))
            for fixture in ("missing", "malformed", "wrongPolicy", "deadPath"):
                expected = "BLOCKED_NO_ATTESTED_RESPONSE" if fixture == "deadPath" else "BLOCKED_CONFIG_PRECHECK"
                supported &= collect(package, f"{experiment}-{fixture}", component, expected,
                                     ("--es", "fixture", fixture))
(arg.output / "artifacts.txt").write_text("\n".join(metadata) + "\n")
raise SystemExit(0 if supported else 1)
