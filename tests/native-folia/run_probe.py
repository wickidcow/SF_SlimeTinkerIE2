#!/usr/bin/env python3
"""Disposable native Folia gameplay/restart proof using the unchanged distributable JAR."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import time
import urllib.request
import uuid
import zipfile

# Folia does not use Bukkit's numbered task exception message. Keep all four
# native scheduler formats fatal, including errors logged during shutdown.
RUNTIME_FAILURE = re.compile(
    r"TINKER_FOLIA_PROBE_FAIL|DOCTOR_MONITOR_FAILED|Thread failed main thread check|"
    r"Error occurred while (?:enabling|disabling) SlimeTinker|"
    r"Could not pass event .* to SlimeTinker|"
    r"(?:Task #\d+|(?:Async|Entity|Global|Location) task) for SlimeTinker\b[^\r\n]*generated an exception"
)

def require(condition, message):
    if not condition:
        raise RuntimeError(message)

def require_clean_runtime(output):
    require(not RUNTIME_FAILURE.search(output), "runtime ownership or plugin error")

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
    with zipfile.ZipFile(source) as original:
        require(len(original.namelist()) == len(set(original.namelist())), "duplicate archive members")
        descriptor = original.read("plugin.yml")
        require(re.findall(rb"(?m)^folia-supported:\s*(true|false)\s*$", descriptor) == [b"true"],
                "distributable candidate must declare native Folia support")
    shutil.copyfile(source, target)
    require(sha(source) == sha(target), "loaded candidate differs from the raw distributable")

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
    staged = plugins / "SlimeTinker.jar"
    stage(candidate, staged)
    with zipfile.ZipFile(core) as archive:
        core_properties = archive.read("git.properties").decode("utf-8")
    core_source = re.search(r"(?m)^git.source.commit=([0-9a-f]{40})$", core_properties)
    require(core_source is not None, "native core lacks exact source identity")
    # Published minecraft-protocol supports 26.1. These immutable test-only
    # translators connect real 26.1 clients to the unmodified native 26.3 server.
    # They change network encoding, not the server's player/entity scheduler.
    bridge = []
    for name, digest in (
        ("ViaVersion", "f7ee2e4f5bc9fd3fa93f4f5ae7e8a2292eb8adf8a0fbdbffbf880833bb4d7259"),
        ("ViaBackwards", "181f3aadbd172ddc1819e2114d0c2aeccc640f2f1adf6d92144bfbedf1a96e83"),
    ):
        bridge_url = f"https://github.com/ViaVersion/{name}/releases/download/5.12.3/{name}-5.12.3.jar"
        artifact = plugins / f"{name}-5.12.3.jar"
        artifact.write_bytes(fetch(bridge_url))
        require(sha(artifact) == digest, "test client bridge checksum mismatch")
        with zipfile.ZipFile(artifact) as archive:
            require(re.search(rb"(?m)^folia-supported:\s*true\s*$", archive.read("plugin.yml")),
                    "test client bridge lacks native Folia admission")
        bridge.append({"name": name, "version": "5.12.3", "sha256": digest, "url": bridge_url})
    (root / "provenance.json").write_text(json.dumps({
        "scope": "native Folia gameplay and clean-restart validation",
        "candidate_sha256": sha(candidate), "staged_sha256": sha(staged),
        "addon_source": os.environ.get("GITHUB_SHA"), "core_source": core_source.group(1),
        "raw_candidate": True,
        "core_sha256": sha(core), "server_sha256": sha(server), "server_build": build["id"],
        "minecraft": "26.3", "server_url": url, "client_protocol": "26.1",
        "test_only_protocol_bridge": bridge}, indent=2))
    with (root / "bootstrap.log").open("w") as log:
        subprocess.run(["java", "-jar", "folia.jar", "--version"], cwd=root, stdout=log,
                       stderr=subprocess.STDOUT, check=True, timeout=240)
    libs = list((root / "libraries").rglob("*.jar"))
    require(bool(libs), "runtime libraries missing")
    # Folia 26.3 uses JSpecify internally, but the legacy event constructors
    # retained for the supported 1.21.11 floor still reference JetBrains types.
    annotations = root / "annotations-26.0.2.jar"
    annotations.write_bytes(fetch("https://repo.maven.apache.org/maven2/org/jetbrains/annotations/26.0.2/annotations-26.0.2.jar"))
    require(sha(annotations) == "2037be378980d3ba9333e97955f3b2cde392aa124d04ca73ce2eee6657199297",
            "compile-only annotations checksum mismatch")
    libs.append(annotations)
    here = Path(__file__).resolve().parent
    classes = root / "classes"
    classes.mkdir()
    subprocess.run(["javac", "--release", "21", "-cp", ":".join(map(str, [core, candidate, *libs])),
                    "-d", str(classes), *map(str, sorted(here.glob("*.java")))], check=True, timeout=120)
    shutil.copyfile(here / "plugin.yml", classes / "plugin.yml")
    subprocess.run(["jar", "cf", str(plugins / "TinkerFoliaProbe.jar"), "-C", str(classes), "."], check=True)
    (root / "config").mkdir(exist_ok=True)
    (root / "config/paper-global.yml").write_text("threaded-regions:\n  threads: 2\n")
    (root / "eula.txt").write_text("eula=true\n")
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
    (root / "server.properties").write_text(f"online-mode=false\nserver-ip=127.0.0.1\nserver-port={port}\n"
        "level-name=tinker-folia-probe\nlevel-type=minecraft:flat\ngenerate-structures=false\n"
        'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:stone","height":2},{"block":"minecraft:grass_block","height":1}],"biome":"minecraft:plains"}\n'
        "view-distance=2\nsimulation-distance=2\nmax-players=4\npause-when-empty-seconds=-1\n"
        "enforce-secure-profile=false\nwhite-list=true\n")
    (root / "whitelist.json").write_text(json.dumps([
        {"name": name, "uuid": str(uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + name).encode()).digest(), version=3))}
        for name in ("TinkerProbeA", "TinkerProbeB")
    ]))
    seed = boot(root, plugins, "seed", port, here / "client/clients.js")
    restart = boot(root, plugins, "restart", port, here / "client/clients.js")
    (root / "PASS.txt").write_text(seed + restart +
        "Native Folia gameplay and clean-restart validation with the byte-identical distributable JAR.\n")

def boot(root, plugins, stage, port, client_script):
    proof = plugins / "TinkerFoliaProbe"
    logfile = root / f"{stage}.log"
    for marker in ("PASS.txt", "FAIL.txt"):
        (proof / marker).unlink(missing_ok=True)
    with logfile.open("w") as log:
        clients = None
        client_log = (root / f"{stage}-clients.log").open("w")
        process = subprocess.Popen(["java", "-Xms512M", "-Xmx2G", "-Dterminal.jline=false",
            "-Dterminal.ansi=false", "-Dtinker.probe.doctorMonitor=true", "-jar", "folia.jar", "--nogui"], cwd=root,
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
            clients = subprocess.Popen(["node", str(client_script), str(port)], stdout=client_log,
                                       stderr=subprocess.STDOUT, text=True)
            deadline = time.monotonic() + 90
            while time.monotonic() < deadline:
                require(clients.poll() is None, "native protocol clients exited before joining")
                connections = (root / f"{stage}-clients.log").read_text(errors="replace")
                if all(f"NATIVE_CLIENT_LOGIN {name}" in connections for name in ("TinkerProbeA", "TinkerProbeB")):
                    break
                time.sleep(1)
            else:
                raise TimeoutError("two actual local test players did not join")
            process.stdin.write(f"tinkerfoliaprobe {stage}\n")
            process.stdin.flush()
            deadline = time.monotonic() + 150
            while time.monotonic() < deadline:
                require(process.poll() is None, "server exited during probe")
                require(clients.poll() is None, "native protocol clients exited during probe")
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
            print((root / f"{stage}-clients.log").read_text(errors="replace")[-4000:], file=sys.stderr, flush=True)
            raise
        finally:
            if clients is not None and clients.poll() is None:
                clients.terminate()
                clients.wait(timeout=15)
            client_log.close()
            if process.poll() is None:
                process.kill()
                process.wait(timeout=15)
    output = logfile.read_text(errors="replace")
    require(output.count("TINKER_FOLIA_DISTINCT_REGIONS") == 1, "missing distinct ownership receipt")
    require(output.count("TINKER_FOLIA_PROBE_PASS") == 1, "missing unique proof marker")
    require(output.count("TINKER_FOLIA_SMELTERY_PASS") == 2, "both real smeltery receipts required")
    require(output.count("TINKER_FOLIA_MODIFIER_CONSERVATION_PASS") == 2, "both full modifier craft proofs required")
    require(output.count("TINKER_FOLIA_PLAYER_PASS") == 2, "both actual connected player receipts required")
    require(output.count("TINKER_FOLIA_LAPIS_DROPS_PASS") == 2, "both native death-drop conservation receipts required")
    require(output.count("TINKER_FOLIA_ENTITY_SWAP_PASS") == 12, "all six swap outcomes in both regions are required")
    require(output.count("TINKER_FOLIA_TEMPORARY_RECOVERY_PASS") == 2, "both temporary-state lifecycle receipts required")
    require(output.count("TINKER_FOLIA_TEMPORARY_UNLOAD_PASS") == 2, "both actual chunk unload/load receipts required")
    require(output.count("TINKER_FOLIA_METRICS_PASS") == 1, "Folia metrics dispatcher proof missing")
    require(output.count("DOCTOR_MONITOR_VERIFIED") == 1, "real-player Doctor inventory identity proof missing")
    if stage == "seed":
        require(output.count("TINKER_FOLIA_ITEM_PASS") == 1, "item conservation receipt missing")
    require_clean_runtime(output)
    return (proof / "PASS.txt").read_text()

if __name__ == "__main__":
    main()
