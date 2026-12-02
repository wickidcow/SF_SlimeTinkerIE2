#!/usr/bin/env python3
"""Disposable Folia gameplay probe. Never publish the descriptor-modified test JAR."""
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
import urllib.request
import zipfile

def require(condition, message):
    if not condition:
        raise RuntimeError(message)

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "SlimeTinker-Folia-Probe/1.0 (https://github.com/wickidcow/SF_SlimeTinkerIE2)"})
    for attempt in range(4):
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                return response.read()
        except Exception:
            if attempt == 3:
                raise
            time.sleep(2 ** attempt)

def stage(source, target):
    with zipfile.ZipFile(source) as original, zipfile.ZipFile(target, "w") as staged:
        require(len(original.namelist()) == len(set(original.namelist())), "duplicate archive members")
        descriptor = original.read("plugin.yml")
        require(b"folia-supported:" not in descriptor, "unexpected candidate descriptor")
        for entry in original.infolist():
            payload = original.read(entry.filename)
            if entry.filename == "plugin.yml":
                payload += b"\nfolia-supported: true\n"
            staged.writestr(entry, payload)
    with zipfile.ZipFile(source) as original, zipfile.ZipFile(target) as staged:
        require(set(original.namelist()) == set(staged.namelist()), "archive member mismatch")
        require(all(original.read(name) == staged.read(name) for name in original.namelist()
                    if name != "plugin.yml"), "non-descriptor content changed")

def main():
    core, candidate, root = map(lambda p: Path(p).resolve(), sys.argv[1:])
    root.mkdir(parents=True, exist_ok=False)
    builds = json.loads(fetch("https://fill.papermc.io/v3/projects/folia/versions/26.3/builds"))
    build = max(builds, key=lambda row: row["id"])
    download = build["downloads"]["server:default"]
    url, expected = download["url"], download["checksums"]["sha256"]
    require(url.startswith("https://fill-data.papermc.io/") and re.fullmatch(r"[0-9a-fA-F]{64}", expected),
            "untrusted server download or missing digest")
    server = root / "folia.jar"
    server.write_bytes(fetch(url))
    require(sha(server) == expected.lower(), "server checksum mismatch")
    plugins = root / "plugins"
    plugins.mkdir()
    (plugins / "bStats").mkdir()
    (plugins / "bStats/config.yml").write_text("enabled: false\n")
    shutil.copyfile(core, plugins / "Slimefun.jar")
    staged = plugins / "SlimeTinker-EXPERIMENTAL-TEST-ONLY.jar"
    stage(candidate, staged)
    (root / "provenance.json").write_text(json.dumps({
        "scope": "experimental descriptor-only staged candidate; not release certification",
        "candidate_sha256": sha(candidate), "staged_sha256": sha(staged),
        "core_sha256": sha(core), "server_sha256": sha(server), "server_build": build["id"],
        "minecraft": "26.3", "server_url": url}, indent=2))
    with (root / "bootstrap.log").open("w") as log:
        subprocess.run(["java", "-jar", "folia.jar", "--version"], cwd=root, stdout=log,
                       stderr=subprocess.STDOUT, check=True, timeout=240)
    libs = list((root / "libraries").rglob("*.jar"))
    require(bool(libs), "runtime libraries missing")
    here = Path(__file__).resolve().parent
    classes = root / "classes"
    classes.mkdir()
    subprocess.run(["javac", "--release", "21", "-cp", ":".join(map(str, [core, candidate, *libs])),
                    "-d", str(classes), str(here / "TinkerFoliaProbe.java")], check=True, timeout=120)
    shutil.copyfile(here / "plugin.yml", classes / "plugin.yml")
    subprocess.run(["jar", "cf", str(plugins / "TinkerFoliaProbe.jar"), "-C", str(classes), "."], check=True)
    (root / "config").mkdir(exist_ok=True)
    (root / "config/paper-global.yml").write_text("threaded-regions:\n  threads: 2\n")
    (root / "eula.txt").write_text("eula=true\n")
    (root / "server.properties").write_text("online-mode=false\nserver-ip=127.0.0.1\nserver-port=0\n"
        "level-name=tinker-folia-probe\nlevel-type=minecraft:flat\ngenerate-structures=false\n"
        "view-distance=2\nsimulation-distance=2\nmax-players=1\npause-when-empty-seconds=-1\n")
    seed = boot(root, plugins, "seed")
    restart = boot(root, plugins, "restart")
    (root / "PASS.txt").write_text(seed + restart +
        "Experimental descriptor-only test; not complete player combat, protection or release certification.\n")

def boot(root, plugins, stage):
    proof = plugins / "TinkerFoliaProbe"
    logfile = root / f"{stage}.log"
    for marker in ("PASS.txt", "FAIL.txt"):
        (proof / marker).unlink(missing_ok=True)
    with logfile.open("w") as log:
        process = subprocess.Popen(["java", "-Xms512M", "-Xmx2G", "-Dterminal.jline=false",
            "-Dterminal.ansi=false", "-jar", "folia.jar", "--nogui"], cwd=root,
            stdin=subprocess.PIPE, stdout=log, stderr=subprocess.STDOUT, text=True)
        try:
            deadline = time.monotonic() + 360
            while time.monotonic() < deadline:
                require(process.poll() is None, "server exited before startup")
                if "Done (" in logfile.read_text(errors="replace"):
                    break
                time.sleep(1)
            else:
                raise TimeoutError("native Folia startup")
            process.stdin.write(f"tinkerfoliaprobe {stage}\n")
            process.stdin.flush()
            deadline = time.monotonic() + 150
            while time.monotonic() < deadline:
                require(process.poll() is None, "server exited during probe")
                if (proof / "FAIL.txt").exists():
                    reason = (proof / "FAIL.txt").read_text(errors="replace")
                    (root / "FAIL.txt").write_text(reason)
                    raise RuntimeError("native probe failed: " + reason)
                if (proof / "PASS.txt").is_file():
                    break
                time.sleep(1)
            else:
                raise TimeoutError("native Folia gameplay proof missing")
            process.stdin.write("stop\n")
            process.stdin.flush()
            require(process.wait(timeout=120) == 0, "unclean shutdown")
        except Exception:
            # Flush the useful server diagnostic to Actions even when artifact
            # retrieval is unavailable. Keep the exact failure as a failed gate.
            print(logfile.read_text(errors="replace")[-18000:], file=sys.stderr, flush=True)
            raise
        finally:
            if process.poll() is None:
                process.kill()
                process.wait(timeout=15)
    output = logfile.read_text(errors="replace")
    require(output.count("TINKER_FOLIA_DISTINCT_REGIONS") == 1, "missing distinct ownership receipt")
    require(output.count("TINKER_FOLIA_PROBE_PASS") == 1, "missing unique proof marker")
    require(output.count("TINKER_FOLIA_SMELTERY_PASS") == 2, "both real smeltery receipts required")
    if stage == "seed":
        require(output.count("TINKER_FOLIA_ITEM_PASS") == 1, "item conservation receipt missing")
        require(output.count("TINKER_FOLIA_TEMPORARY_SEED") == 2, "both pending trait states required")
    else:
        require(output.count("TINKER_FOLIA_TEMPORARY_RESTART_PASS") == 2, "both temporary recovery receipts required")
    require("TINKER_FOLIA_PROBE_FAIL" not in output, "failure marker")
    require(not re.search(r"Error occurred while enabling SlimeTinker|Could not pass event .* to SlimeTinker|Thread failed main thread check", output), "runtime ownership or plugin error")
    return (proof / "PASS.txt").read_text()

if __name__ == "__main__":
    main()
