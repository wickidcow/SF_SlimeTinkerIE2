#!/usr/bin/env python3
"""Admit one exact master build, verify its native evidence, publish a new version.

Only the explicit ``publish`` subcommand writes to GitHub. It creates a fresh tag
and draft, uploads the admitted bytes, verifies their server digests, and publishes
that draft. Existing tags and releases are never reused, edited, or deleted.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import struct
import sys
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

REPOSITORY = "wickidcow/SF_SlimeTinkerIE2"
CORE_SOURCE = "bce0917adbba4ee87e862f177fd6b4f0d39c4328"
PAPER_VERSIONS = ("1.21.11", "26.2", "26.3")
API_VERSIONS = ("1.21.11-R0.1-SNAPSHOT", "26.2.build.123-stable", "26.3.build.270-stable")
REQUIRED_JOBS = (
    "build", "Build pinned Legacy core for native smoke",
    *(f"Native Paper {version} startup and restart" for version in PAPER_VERSIONS),
    "Native Folia 26.3 multi-region gameplay and restart",
)
SWAP_MODES = ("ACCEPT", "CANCEL_FIRST", "CANCEL_SECOND", "CANCEL_RETURN", "MOVE_SECOND", "MOVE_FIRST")
HASH = re.compile(r"[0-9a-f]{64}")
SOURCE = re.compile(r"[0-9a-f]{40}")
RUNTIME_FAILURE = re.compile(
    r"TINKER_FOLIA_PROBE_FAIL|DOCTOR_MONITOR_FAILED|Thread failed main thread check|"
    r"Error occurred while (?:enabling|disabling) SlimeTinker|"
    r"Could not pass event .* to SlimeTinker|"
    r"(?:Task #\d+|(?:Async|Entity|Global|Location) task) for SlimeTinker\b[^\r\n]*generated an exception"
)


class GateError(RuntimeError):
    pass


def require(condition, message):
    if not condition:
        raise GateError(message)


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def text(path):
    return Path(path).read_text(encoding="utf-8")


def read_json(path):
    return json.loads(text(path))


def write_json(path, value):
    Path(path).write_text(json.dumps(value, indent=2, sort_keys=True) + "\n", encoding="utf-8")


def version_parts(version):
    require(re.fullmatch(r"\d+\.\d+\.\d+", version), "Version must be a numeric release version")
    parts = tuple(map(int, version.split(".")))
    require(parts > (2, 0, 7), "Historical 2.0.7 and earlier versions cannot be published")
    return parts


def artifact_names(version):
    version_parts(version)
    return {
        "jar": f"SF_SlimeTinker{version}.jar",
        "build": "slimetinker-test-evidence",
        "core": "slimetinker-native-core",
        **{f"paper_{v.replace('.', '_')}": f"slimetinker-native-paper-{v}" for v in PAPER_VERSIONS},
        "folia": "slimetinker-native-folia-26.3",
    }


def dispatch_context(source, publish=False):
    require(os.environ.get("GITHUB_EVENT_NAME") == "workflow_dispatch", "Only manual dispatch may admit a release")
    require(os.environ.get("GITHUB_REF") == "refs/heads/master", "Release dispatch must select master")
    require(os.environ.get("GITHUB_REPOSITORY") == REPOSITORY, "Unexpected release repository")
    require(SOURCE.fullmatch(source) and os.environ.get("GITHUB_SHA") == source, "Dispatch source SHA mismatch")
    if publish:
        require(os.environ.get("RELEASE_PUBLISH") == "true", "Publication requires explicit publish=true")


class GitHub:
    def __init__(self):
        self.token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
        require(bool(self.token), "A GitHub Actions token is required")

    def request(self, method, path, value=None, absent=False, binary=None):
        url = f"https://api.github.com/repos/{REPOSITORY}/{path}"
        if binary is not None:
            require(re.fullmatch(r"releases/\d+/assets", path), "Unexpected asset upload endpoint")
            url = f"https://uploads.github.com/repos/{REPOSITORY}/{path}?name={urllib.parse.quote(binary.name)}"
        data = binary.read_bytes() if binary is not None else (
            json.dumps(value).encode("utf-8") if value is not None else None)
        request = urllib.request.Request(url, data=data, method=method, headers={
            "Authorization": f"Bearer {self.token}", "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28", "User-Agent": "SlimeTinker-immutable-release",
            "Content-Type": "application/octet-stream" if binary is not None else "application/json",
        })
        try:
            with urllib.request.urlopen(request, timeout=90) as response:
                return json.load(response)
        except urllib.error.HTTPError as error:
            if absent and method == "GET" and error.code == 404:
                return None
            # Never treat authorization, rate-limit, or service errors as absence.
            raise GateError(f"GitHub {method} {path} returned HTTP {error.code}") from error

    def get(self, path, absent=False):
        return self.request("GET", path, absent=absent)

    def collection(self, path, key):
        separator = "&" if "?" in path else "?"
        result = self.get(f"{path}{separator}per_page=100")
        rows = result.get(key)
        require(isinstance(rows, list) and result.get("total_count") == len(rows),
                f"Incomplete or unexpectedly large {key} API response")
        return rows


def validate_run(run, jobs, artifacts, source, run_id, version):
    require(SOURCE.fullmatch(source), "Invalid source SHA")
    require(run.get("id") == run_id and run.get("head_sha") == source, "Build run does not match exact dispatch source")
    require(run.get("name") == "Build SlimeTinker" and run.get("path") == ".github/workflows/build.yml",
            "Admission requires the reviewed Build SlimeTinker workflow")
    require(run.get("event") == "push" and run.get("head_branch") == "master", "Build must be a master push")
    require(run.get("repository", {}).get("full_name") == REPOSITORY
            and run.get("head_repository", {}).get("full_name") == REPOSITORY, "Foreign build repository")
    require(run.get("status") == "completed" and run.get("conclusion") == "success", "Build run has not succeeded")
    require(isinstance(run.get("run_attempt"), int) and run["run_attempt"] > 0, "Missing run attempt")
    admitted_jobs = {}
    for name in REQUIRED_JOBS:
        selected = [job for job in jobs if job.get("name") == name]
        require(len(selected) == 1, f"Missing or duplicate required job: {name}")
        job = selected[0]
        require(job.get("run_id") == run_id and job.get("head_sha") == source, f"Foreign job: {name}")
        require(job.get("status") == "completed" and job.get("conclusion") == "success", f"Required job failed/skipped: {name}")
        admitted_jobs[name] = job["id"]
    admitted_artifacts = {}
    for key, name in artifact_names(version).items():
        selected = [artifact for artifact in artifacts if artifact.get("name") == name]
        require(len(selected) == 1, f"Missing or duplicate artifact: {name}")
        artifact = selected[0]
        receipt = artifact.get("workflow_run", {})
        require(receipt.get("id") == run_id and receipt.get("head_sha") == source
                and receipt.get("head_branch") == "master", f"Foreign artifact: {name}")
        require(artifact.get("expired") is False and artifact.get("size_in_bytes", 0) > 0, f"Expired/empty artifact: {name}")
        require(re.fullmatch(r"sha256:[0-9a-f]{64}", artifact.get("digest") or ""), f"Missing artifact digest: {name}")
        admitted_artifacts[key] = {field: artifact[field] for field in ("id", "name", "digest", "size_in_bytes")}
    return {
        "schema": 1, "repository": REPOSITORY, "source_commit": source,
        "version": version, "tag": f"v{version}", "build_run_id": run_id,
        "build_run_attempt": run["run_attempt"], "core_source": CORE_SOURCE,
        "jobs": admitted_jobs, "artifacts": admitted_artifacts,
    }


def admit(api, source, run_id, version):
    version_parts(version)
    require(api.get("git/ref/heads/master").get("object", {}).get("sha") == source,
            "Master advanced; obtain a successful build for the current source")
    require(api.get(f"git/ref/tags/v{version}", absent=True) is None, "Tag already exists; immutable versions cannot be reused")
    require(api.get(f"releases/tags/v{version}", absent=True) is None, "Release already exists; immutable versions cannot be reused")
    run = api.get(f"actions/runs/{run_id}")
    jobs = api.collection(f"actions/runs/{run_id}/jobs?filter=latest", "jobs")
    artifacts = api.collection(f"actions/runs/{run_id}/artifacts", "artifacts")
    return validate_run(run, jobs, artifacts, source, run_id, version)


def checksum_lines(path):
    result = {}
    for line in text(path).splitlines():
        match = re.fullmatch(r"([0-9a-f]{64}) [ *](.+)", line)
        require(match and match[2] not in result, f"Malformed/duplicate checksum line in {path}")
        result[match[2]] = match[1]
    require(bool(result), f"No checksums in {path}")
    return result


def key_values(path):
    result = {}
    for line in text(path).splitlines():
        key, separator, value = line.partition("=")
        require(separator and key not in result, f"Malformed/duplicate source receipt in {path}")
        result[key] = value
    return result


def verify_jar(jar, version):
    with zipfile.ZipFile(jar) as archive:
        names = archive.namelist()
        require(len(names) == len(set(names)) and archive.testzip() is None, "Corrupt or duplicate-entry release JAR")
        descriptor = archive.read("plugin.yml").decode("utf-8")
        for key, expected in (("name", "SlimeTinker"), ("version", version), ("folia-supported", "true")):
            values = re.findall(rf"(?m)^{key}:\s*['\"]?([^'\"\n]+?)['\"]?\s*$", descriptor)
            require(values == [expected], f"Release descriptor must declare {key}: {expected}")
        require("io/github/sefiraat/slimetinker/SlimeTinker.class" in names, "Plugin main class missing")
        require("io/github/sefiraat/slimetinker/utils/TinkerItemPresentation.class" in names,
                "Historical item renderer missing")
        classes = 0
        for name in names:
            require(not name.startswith(("org/junit/", "org/mockito/", "org/mockbukkit/", "be/seeseemelk/mockbukkit/",
                                         "io/github/thebusybiscuit/slimefun4/", "io/github/wickidcow/validation/")),
                    f"Foreign core/test class in release JAR: {name}")
            if not name.endswith(".class"):
                continue
            overlay = re.match(r"META-INF/versions/(\d+)/", name)
            if overlay and int(overlay[1]) > 21:
                continue
            data = archive.read(name)
            require(len(data) >= 8 and data[:4] == b"\xca\xfe\xba\xbe", f"Invalid class: {name}")
            minor, major = struct.unpack(">HH", data[4:8])
            require(major <= 65 and minor != 65535, f"Release exceeds non-preview Java21: {name}")
            classes += 1
        require(classes > 0, "Release JAR has no applicable Java classes")


def verify_tests(build):
    totals = {}
    for version in API_VERSIONS:
        reports = sorted((build / f"tests-{version}").glob("TEST-*.xml"))
        require(bool(reports), f"Missing JUnit evidence for {version}")
        total = 0
        for report in reports:
            suite = ET.parse(report).getroot()
            require(suite.tag == "testsuite" and int(suite.get("tests", "0")) > 0, f"Empty JUnit suite: {report}")
            require(all(int(suite.get(key, "0")) == 0 for key in ("failures", "errors", "skipped")),
                    f"JUnit failure/error/skip: {report}")
            total += int(suite.get("tests"))
        totals[version] = total
    return totals


def one_marker(output, marker, count=1):
    require(output.count(marker) == count, f"Expected {count} occurrences of {marker}")


def clean_runtime(output, version):
    require(not RUNTIME_FAILURE.search(output), "Native runtime failure marker present")
    one_marker(output, f"Enabling SlimeTinker v{version}")
    require("Done (" in output and "Stopping server" in output, "Native clean startup/shutdown evidence missing")


def verify_paper(root, source, core_sha, raw_hash, core_hash, version, minecraft):
    require(key_values(root / "source.txt") == {
        "addon_source": source, "core_source": core_sha, "minecraft": minecraft,
    }, f"Paper {minecraft} source receipt mismatch")
    require(checksum_lines(root / "SHA256SUMS") == {
        "native-core/Slimefun.jar": core_hash, f"native-addon/SF_SlimeTinker{version}.jar": raw_hash,
    }, f"Paper {minecraft} used different core/addon bytes")
    smoke = root / "smoke"
    require("Required addon Paper runtime smoke: PASS" in text(smoke / "smoke-result.txt").splitlines(),
            f"Paper {minecraft} smoke did not pass")
    for boot in ("first", "second"):
        clean_runtime(text(smoke / f"{boot}.normalized.log"), version)
    if minecraft == "26.3":
        recovery = root / "recovery"
        require("native chest tool and damaged armour recovery PASS" in text(recovery / "PASS.txt"),
                "Published old-tool recovery proof missing")
        for boot in ("seed", "candidate", "replay"):
            output = text(recovery / f"{boot}.log")
            one_marker(output, f"TINKER_RECOVERY_{boot.upper()}_PASS")
            require("TINKER_RECOVERY_" + boot.upper() + "_FAIL" not in output,
                    "Historical recovery failure marker present")


def verify_folia(root, admission, raw_hash, core_hash):
    require(not (root / "FAIL.txt").exists(), "Folia failure receipt exists")
    require(bool(text(root / "PASS.txt").strip()), "Folia success receipt missing")
    provenance = read_json(root / "provenance.json")
    require(provenance.get("raw_candidate") is True
            and provenance.get("scope") == "native Folia gameplay and clean-restart validation",
            "Experimental descriptor-modified Folia evidence is not release evidence")
    require(provenance.get("candidate_sha256") == raw_hash == provenance.get("staged_sha256"),
            "Folia did not load the byte-identical raw release JAR")
    require(provenance.get("core_sha256") == core_hash
            and provenance.get("core_source") == admission["core_source"]
            and provenance.get("addon_source") == admission["source_commit"], "Folia core/source provenance mismatch")
    require(provenance.get("minecraft") == "26.3" and HASH.fullmatch(provenance.get("server_sha256", ""))
            and isinstance(provenance.get("server_build"), int), "Missing native Folia server provenance")
    require(provenance.get("server_url", "").startswith("https://fill-data.papermc.io/"), "Unexpected Folia server origin")
    player_ids = None
    for boot, restart in (("seed", "false"), ("restart", "true")):
        output = text(root / f"{boot}.log")
        clean_runtime(output, admission["version"])
        for marker, count in (
            ("TINKER_FOLIA_DISTINCT_REGIONS", 1), ("TINKER_FOLIA_PROBE_PASS", 1),
            ("TINKER_FOLIA_METRICS_PASS", 1), ("TINKER_FOLIA_PLAYER_PASS", 2),
            ("TINKER_FOLIA_LAPIS_DROPS_PASS", 2),
            ("TINKER_FOLIA_MODIFIER_CONSERVATION_PASS", 2), ("TINKER_FOLIA_SMELTERY_PASS", 2),
            ("TINKER_FOLIA_ENTITY_SWAP_PASS", 12), ("TINKER_FOLIA_TEMPORARY_RECOVERY_PASS", 2),
            ("TINKER_FOLIA_TEMPORARY_UNLOAD_PASS", 2),
            ("DOCTOR_MONITOR_VERIFIED", 1),
        ):
            one_marker(output, marker, count)
        ids = re.findall(r"TINKER_FOLIA_PLAYER_PASS ([0-9a-f-]{36}) [^\n]*restart=" + restart + r"(?:\s|$)", output)
        require(len(ids) == 2 and len(set(ids)) == 2, f"{boot}: two distinct connected player receipts required")
        if player_ids is not None:
            require(set(ids) == player_ids, "Different players after restart cannot prove saved inventory continuity")
        player_ids = set(ids)
        lapis_ids = re.findall(r"TINKER_FOLIA_LAPIS_DROPS_PASS ([0-9a-f-]{36}) ", output)
        require(len(lapis_ids) == 2 and set(lapis_ids) == player_ids,
                f"{boot}: native Lapis death-drop receipts must cover both verified players")
        for index in (1, 2):
            one_marker(output, f"TINKER_FOLIA_TEMPORARY_RECOVERY_PASS index={index} restart={restart}")
            one_marker(output, f"TINKER_FOLIA_TEMPORARY_UNLOAD_PASS index={index} restart={restart}")
            one_marker(output, f"TINKER_FOLIA_SMELTERY_PASS index={index} ")
        for mode in SWAP_MODES:
            one_marker(output, f"TINKER_FOLIA_ENTITY_SWAP_PASS {mode} ", 2)
        for line in output.splitlines():
            if "DOCTOR_MONITOR_VERIFIED" in line:
                require(all(f"{key}=true" in line for key in ("two_real_players", "registered_match", "style_candidate",
                            "typed_pdc_distinct", "all_inventory_native_bytes_preserved", "stopped")),
                        "Incomplete active Doctor monitor proof")
        clients = text(root / f"{boot}-clients.log")
        for name in ("TinkerProbeA", "TinkerProbeB"):
            one_marker(clients, f"NATIVE_CLIENT_LOGIN {name}")
        if boot == "seed":
            one_marker(output, "TINKER_FOLIA_ITEM_PASS")


def verify_evidence(admission, evidence, output):
    require(admission.get("schema") == 1 and admission.get("repository") == REPOSITORY
            and admission.get("core_source") == CORE_SOURCE, "Unexpected admission schema/repository/core")
    version = admission["version"]
    version_parts(version)
    jar_name = artifact_names(version)["jar"]
    jar = evidence / "raw" / jar_name
    verify_jar(jar, version)
    raw_hash = digest(jar)
    build = evidence / "build"
    require(text(build / "source-commit.txt").strip() == admission["source_commit"], "Build evidence has stale source")
    require(checksum_lines(build / "SHA256SUMS") == {f"dist/{jar_name}": raw_hash}, "Raw JAR differs from build hash")
    require(admission["artifacts"]["jar"]["digest"] == f"sha256:{raw_hash}", "Raw artifact digest mismatch")
    core = evidence / "core"
    core_hash = digest(core / "Slimefun.jar")
    require(text(core / "source-commit.txt").strip() == CORE_SOURCE, "Native core source differs from reviewed pin")
    require(checksum_lines(core / "SHA256SUMS") == {"Slimefun.jar": core_hash}, "Native core hash mismatch")
    totals = verify_tests(build)
    for minecraft in PAPER_VERSIONS:
        verify_paper(evidence / f"paper-{minecraft}", admission["source_commit"], CORE_SOURCE,
                     raw_hash, core_hash, version, minecraft)
    verify_folia(evidence / "folia", admission, raw_hash, core_hash)
    receipt = {**admission, "jar_name": jar_name, "jar_sha256": raw_hash, "jar_bytes": jar.stat().st_size,
               "core_sha256": core_hash, "junit_tests": totals, "native_evidence": "verified"}
    output.mkdir(parents=True, exist_ok=False)
    shutil.copyfile(jar, output / jar_name)
    (output / "SHA256SUMS").write_text(f"{raw_hash}  {jar_name}\n", encoding="utf-8")
    write_json(output / "RELEASE_ADMISSION.json", receipt)
    return receipt


def verify_stage(stage, source, run_id, version):
    receipt = read_json(stage / "RELEASE_ADMISSION.json")
    require(receipt.get("repository") == REPOSITORY and receipt.get("source_commit") == source
            and receipt.get("build_run_id") == run_id and receipt.get("version") == version
            and receipt.get("core_source") == CORE_SOURCE and receipt.get("native_evidence") == "verified",
            "Prepared release receipt does not match this dispatch")
    jar_name = artifact_names(version)["jar"]
    require(receipt.get("jar_name") == jar_name, "Unexpected prepared asset name")
    jar = stage / jar_name
    verify_jar(jar, version)
    require(digest(jar) == receipt.get("jar_sha256") and jar.stat().st_size == receipt.get("jar_bytes"),
            "Prepared raw JAR changed")
    require(receipt.get("artifacts", {}).get("jar", {}).get("digest") == f"sha256:{digest(jar)}",
            "Prepared JAR differs from admitted build artifact")
    require(checksum_lines(stage / "SHA256SUMS") == {jar_name: receipt["jar_sha256"]}, "Prepared checksum changed")
    return receipt


def publish_new(api, stage, notes, source, run_id, version):
    receipt = verify_stage(stage, source, run_id, version)
    current = admit(api, source, run_id, version)
    require(all(receipt.get(key) == value for key, value in current.items()), "Build admission changed before publication")
    body = text(notes).strip()
    require(bool(body), "Release notes are missing")
    tag = f"v{version}"
    # GitHub rejects an existing ref atomically; never update_ref or force-push.
    ref = api.request("POST", "git/refs", {"ref": f"refs/tags/{tag}", "sha": source})
    require(ref.get("ref") == f"refs/tags/{tag}" and ref.get("object", {}).get("sha") == source,
            "Fresh tag did not target the admitted source")
    release = api.request("POST", "releases", {
        "tag_name": tag, "target_commitish": source, "name": f"SlimeTinker {version}",
        "body": body, "draft": True, "prerelease": False,
    })
    require(isinstance(release.get("id"), int) and release.get("draft") is True
            and release.get("tag_name") == tag, "Fresh draft release creation failed")
    release_id = release["id"]
    assets = [stage / receipt["jar_name"], stage / "SHA256SUMS", stage / "RELEASE_ADMISSION.json"]
    for asset in assets:
        uploaded = api.request("POST", f"releases/{release_id}/assets", binary=asset)
        require(uploaded.get("name") == asset.name and uploaded.get("state") == "uploaded"
                and uploaded.get("size") == asset.stat().st_size and uploaded.get("digest") == f"sha256:{digest(asset)}",
                f"Server did not confirm exact uploaded bytes: {asset.name}")
    # Only the brand-new draft created above can be finalized. Never patch a
    # release discovered by tag, upload --clobber, or repair an old release here.
    latest = api.get(f"releases/{release_id}")
    require(latest.get("draft") is True and latest.get("tag_name") == tag, "Draft changed before finalization")
    actual_assets = latest.get("assets", [])
    require(len(actual_assets) == len(assets), "Draft asset set changed before finalization")
    for asset in assets:
        selected = [row for row in actual_assets if row.get("name") == asset.name]
        require(len(selected) == 1 and selected[0].get("digest") == f"sha256:{digest(asset)}"
                and selected[0].get("size") == asset.stat().st_size and selected[0].get("state") == "uploaded",
                f"Draft asset changed before finalization: {asset.name}")
    require(api.get("git/ref/heads/master").get("object", {}).get("sha") == source,
            "Master advanced during upload; new draft remains unpublished")
    require(api.get(f"git/ref/tags/{tag}").get("object", {}).get("sha") == source, "Fresh tag changed before finalization")
    published = api.request("PATCH", f"releases/{release_id}", {"draft": False})
    require(published.get("draft") is False and published.get("id") == release_id
            and published.get("tag_name") == tag, "New release was not finalized")
    return published


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("admit", "verify", "publish"))
    parser.add_argument("--source", required=True)
    parser.add_argument("--run-id", type=int, required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--admission", type=Path, default=Path("admission.json"))
    parser.add_argument("--evidence", type=Path, default=Path("evidence"))
    parser.add_argument("--stage", type=Path, default=Path("release-candidate"))
    args = parser.parse_args()
    try:
        dispatch_context(args.source, publish=args.mode == "publish")
        require(args.run_id > 0, "Invalid source build run id")
        version_parts(args.version)
        if args.mode == "admit":
            receipt = admit(GitHub(), args.source, args.run_id, args.version)
            write_json(args.admission, receipt)
            if os.environ.get("GITHUB_OUTPUT"):
                with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
                    output.write(f"run_id={args.run_id}\n")
                    for key, artifact in receipt["artifacts"].items():
                        output.write(f"{key}_id={artifact['id']}\n")
        elif args.mode == "verify":
            admission = read_json(args.admission)
            require(admission.get("source_commit") == args.source and admission.get("build_run_id") == args.run_id
                    and admission.get("version") == args.version, "Admission file does not match dispatch")
            receipt = verify_evidence(admission, args.evidence, args.stage)
            print(f"VERIFIED {receipt['jar_name']} sha256={receipt['jar_sha256']}")
        else:
            release = publish_new(GitHub(), args.stage, Path(f"docs/releases/{args.version}.md"),
                                  args.source, args.run_id, args.version)
            print(f"PUBLISHED {release['html_url']}")
        return 0
    except (GateError, OSError, ValueError, KeyError, zipfile.BadZipFile, ET.ParseError) as error:
        print(f"RELEASE GATE FAILED: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
