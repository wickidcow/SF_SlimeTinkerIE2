#!/usr/bin/env python3
"""Three clean Paper JVMs: published SlimeTinker seed, candidate, replay."""
from pathlib import Path
import hashlib
import shutil
import subprocess
import sys
import time

OLD_HASH = "d9d6b716a9a9f58dbbf4d8e47995a58b203f471edb46739d79a825935f95391c"
OLD_BYTES = 798911

def require(condition, message):
    if not condition:
        raise RuntimeError(message)

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def boot(root, stage):
    proof = root / "plugins/TinkerRecoveryProbe"
    for suffix in ("pass", "fail"):
        (proof / f"{stage}.{suffix}").unlink(missing_ok=True)
    log_path = root / f"{stage}.log"
    with log_path.open("w", encoding="utf-8") as log:
        server = subprocess.Popen(["java", "-Xms256M", "-Xmx1536M", "-Dterminal.jline=false",
                                   "-Dterminal.ansi=false", "-jar", "paper.jar", "--nogui"],
                                  cwd=root, stdin=subprocess.PIPE, stdout=log,
                                  stderr=subprocess.STDOUT, text=True)
        try:
            deadline = time.monotonic() + 240
            while time.monotonic() < deadline:
                require(server.poll() is None, f"{stage}: startup exited")
                if "Done (" in log_path.read_text(errors="replace"):
                    break
                time.sleep(1)
            else:
                raise TimeoutError(f"{stage}: startup timeout")
            time.sleep(3)
            server.stdin.write(f"tinkerrecovery {stage}\n")
            server.stdin.flush()
            deadline = time.monotonic() + 90
            while time.monotonic() < deadline:
                require(server.poll() is None, f"{stage}: probe exited")
                require(not (proof / f"{stage}.fail").exists(), f"{stage}: probe failed")
                if (proof / f"{stage}.pass").is_file():
                    break
                time.sleep(0.5)
            else:
                raise TimeoutError(f"{stage}: probe timeout")
            server.stdin.write("stop\n")
            server.stdin.flush()
            require(server.wait(timeout=100) == 0, f"{stage}: shutdown not clean")
        finally:
            if server.poll() is None:
                server.kill()
                server.wait(timeout=15)
    require(log_path.read_text(errors="replace").count(f"TINKER_RECOVERY_{stage.upper()}_PASS") == 1,
            f"{stage}: missing unique native marker")

def main():
    server, core, old, new, root = [Path(p).resolve() for p in sys.argv[1:]]
    require(old.stat().st_size == OLD_BYTES and digest(old) == OLD_HASH, "Historical release byte mismatch")
    root.mkdir(parents=True, exist_ok=False)
    shutil.copyfile(server, root / "paper.jar")
    with (root / "bootstrap.log").open("w") as log:
        subprocess.run(["java", "-jar", "paper.jar", "--version"], cwd=root,
                       stdout=log, stderr=subprocess.STDOUT, check=True, timeout=240)
    libs = list((root / "libraries").rglob("*.jar"))
    require(bool(libs), "Paper runtime API unavailable")
    here = Path(__file__).resolve().parent
    classes = root / "classes"
    classes.mkdir()
    subprocess.run(["javac", "--release", "21", "-cp", ":".join(map(str, [core, new, *libs])),
                    "-d", str(classes), str(here / "TinkerRecoveryProbe.java")], check=True, timeout=120)
    shutil.copyfile(here / "plugin.yml", classes / "plugin.yml")
    plugins = root / "plugins"
    plugins.mkdir()
    subprocess.run(["jar", "cf", str(plugins / "TinkerRecoveryProbe.jar"), "-C", str(classes), "."], check=True)
    (plugins / "bStats").mkdir()
    (plugins / "bStats/config.yml").write_text("enabled: false\n")
    (root / "eula.txt").write_text("eula=true\n")
    (root / "server.properties").write_text("online-mode=false\nserver-ip=127.0.0.1\nserver-port=0\n"
        "level-name=tinker-recovery\nlevel-type=minecraft:flat\ngenerate-structures=false\n"
        "view-distance=2\nsimulation-distance=2\nmax-players=1\npause-when-empty-seconds=-1\n")
    shutil.copyfile(core, plugins / "Slimefun.jar")
    shutil.copyfile(old, plugins / "SlimeTinker.jar")
    boot(root, "seed")
    seeds = [root / "plugins/TinkerRecoveryProbe" / name for name in ("tool.bin", "armour.bin")]
    original_hashes = [digest(seed) for seed in seeds]
    shutil.copyfile(new, plugins / "SlimeTinker.jar")
    for stage in ("candidate", "replay"):
        boot(root, stage)
        require([digest(seed) for seed in seeds] == original_hashes, "Seed receipt mutated")
    (root / "PASS.txt").write_text("Published 2.0.7 -> candidate 2.0.8 native chest tool and damaged armour recovery PASS\n"
        "Same pinned core; synthetic tool from actual old template; read-only candidate and replay.\n"
        "Not player inventory, crash-atomic, Folia, or final v83 core proof.\n")

if __name__ == "__main__":
    main()
