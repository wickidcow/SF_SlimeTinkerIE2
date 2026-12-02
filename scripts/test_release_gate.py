"""Adversarial release-admission tests; fixtures are synthetic, not native proof."""
from __future__ import annotations

import copy
import importlib.util
import json
import os
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import patch
import urllib.error
import zipfile

import release_gate as gate

SOURCE = "a" * 40
RUN = 12345
VERSION = "2.0.8"
PLAYER_A = "11111111-1111-3111-8111-111111111111"
PLAYER_B = "22222222-2222-3222-8222-222222222222"
ROOT = Path(__file__).resolve().parents[1]
PROBE_SPEC = importlib.util.spec_from_file_location("native_folia_probe", ROOT / "tests/native-folia/run_probe.py")
PROBE = importlib.util.module_from_spec(PROBE_SPEC)
PROBE_SPEC.loader.exec_module(PROBE)

# These scheduler messages are the native Folia 26.3 scheduler formats, rather
# than Bukkit's "Task #N" format. Even a later error must override every PASS.
RUNTIME_ERRORS = (
    "Entity task for SlimeTinker v2.0.8 generated an exception",
    "Global task for SlimeTinker v2.0.8 generated an exception",
    "Location task for SlimeTinker v2.0.8 in world tinker-folia-probe at -4, 128 generated an exception",
    "Async task for SlimeTinker v2.0.8 generated an exception",
    "Task #127 for SlimeTinker v2.0.8 generated an exception",
    "Error occurred while enabling SlimeTinker v2.0.8 (Is it up to date?)",
    "Error occurred while disabling SlimeTinker v2.0.8",
    "Could not pass event PlayerInteractEvent to SlimeTinker v2.0.8",
    "Thread failed main thread check: Cannot read world asynchronously",
    "DOCTOR_MONITOR_FAILED inventory changed",
    "TINKER_FOLIA_PROBE_FAIL region owner task failed",
)


def metadata():
    run = {
        "id": RUN, "head_sha": SOURCE, "name": "Build SlimeTinker", "path": ".github/workflows/build.yml",
        "event": "push", "head_branch": "master", "status": "completed", "conclusion": "success", "run_attempt": 1,
        "repository": {"full_name": gate.REPOSITORY}, "head_repository": {"full_name": gate.REPOSITORY},
    }
    jobs = [{"id": i + 100, "name": name, "run_id": RUN, "head_sha": SOURCE,
             "status": "completed", "conclusion": "success"} for i, name in enumerate(gate.REQUIRED_JOBS)]
    artifacts = [{"id": i + 200, "name": name, "expired": False, "size_in_bytes": 123,
                  "digest": "sha256:" + "b" * 64,
                  "workflow_run": {"id": RUN, "head_sha": SOURCE, "head_branch": "master"}}
                 for i, name in enumerate(gate.artifact_names(VERSION).values())]
    return run, jobs, artifacts


def write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(value, encoding="utf-8")


def make_jar(path, version=VERSION, folia="true", extra=None):
    path.parent.mkdir(parents=True, exist_ok=True)
    header = b"\xca\xfe\xba\xbe" + struct.pack(">HH", 0, 65)
    with zipfile.ZipFile(path, "w") as archive:
        archive.writestr("plugin.yml", f"name: SlimeTinker\nversion: {version}\nfolia-supported: {folia}\n")
        for name in ("SlimeTinker", "utils/TinkerItemPresentation"):
            archive.writestr(f"io/github/sefiraat/slimetinker/{name}.class", header)
        for name, payload in (extra or {}).items():
            archive.writestr(name, payload)


def boot_log():
    return f"Enabling SlimeTinker v{VERSION}\nDone (2.0s)!\nStopping server\n"


def folia_log(restart):
    flag = str(restart).lower()
    lines = [boot_log(), "TINKER_FOLIA_DISTINCT_REGIONS", "TINKER_FOLIA_PROBE_PASS",
             "TINKER_FOLIA_METRICS_PASS",
             "DOCTOR_MONITOR_VERIFIED two_real_players=true registered_match=true style_candidate=true "
             "typed_pdc_distinct=true all_inventory_native_bytes_preserved=true stopped=true"]
    if not restart:
        lines.append("TINKER_FOLIA_ITEM_PASS")
    for player in (PLAYER_A, PLAYER_B):
        lines.append(f"TINKER_FOLIA_PLAYER_PASS {player} connected player; separate region; restart={flag}")
        lines.append(f"TINKER_FOLIA_LAPIS_DROPS_PASS {player} native death drops preserved")
    for index in (1, 2):
        lines.append(f"TINKER_FOLIA_SMELTERY_PASS index={index} lava=250 buckets=1")
        lines.append(f"TINKER_FOLIA_MODIFIER_CONSERVATION_PASS region={index}")
        lines.append(f"TINKER_FOLIA_TEMPORARY_RECOVERY_PASS index={index} restart={flag}; restoration proof")
        lines.append(f"TINKER_FOLIA_TEMPORARY_UNLOAD_PASS index={index} restart={flag} real unload/load events")
        for mode in gate.SWAP_MODES:
            lines.append(f"TINKER_FOLIA_ENTITY_SWAP_PASS {mode} region={index}")
    return "\n".join(lines) + "\n"


def evidence(root):
    run, jobs, artifacts = metadata()
    jar_name = gate.artifact_names(VERSION)["jar"]
    jar = root / "raw" / jar_name
    make_jar(jar)
    raw_hash = gate.digest(jar)
    artifacts[0]["digest"] = f"sha256:{raw_hash}"
    artifacts[0]["size_in_bytes"] = jar.stat().st_size
    admission = gate.validate_run(run, jobs, artifacts, SOURCE, RUN, VERSION)
    write(root / "build/source-commit.txt", SOURCE + "\n")
    write(root / "build/SHA256SUMS", f"{raw_hash}  dist/{jar_name}\n")
    for api in gate.API_VERSIONS:
        write(root / f"build/tests-{api}/TEST-Contract.xml", '<testsuite tests="7" failures="0" errors="0" skipped="0"/>')
    write(root / "core/Slimefun.jar", "native core fixture; not a runnable server")
    core_hash = gate.digest(root / "core/Slimefun.jar")
    write(root / "core/source-commit.txt", gate.CORE_SOURCE + "\n")
    write(root / "core/SHA256SUMS", f"{core_hash}  Slimefun.jar\n")
    for minecraft in gate.PAPER_VERSIONS:
        paper = root / f"paper-{minecraft}"
        write(paper / "source.txt", f"addon_source={SOURCE}\ncore_source={gate.CORE_SOURCE}\nminecraft={minecraft}\n")
        write(paper / "SHA256SUMS", f"{core_hash}  native-core/Slimefun.jar\n{raw_hash}  native-addon/{jar_name}\n")
        write(paper / "smoke/smoke-result.txt", "Required addon Paper runtime smoke: PASS\n")
        for boot in ("first", "second"):
            write(paper / f"smoke/{boot}.normalized.log", boot_log())
        if minecraft == "26.3":
            write(paper / "recovery/PASS.txt", "Published 2.0.7 -> candidate 2.0.8 native chest tool and damaged armour recovery PASS\n")
            for boot in ("seed", "candidate", "replay"):
                write(paper / f"recovery/{boot}.log", f"TINKER_RECOVERY_{boot.upper()}_PASS\n")
    folia = root / "folia"
    write(folia / "PASS.txt", "native Folia gameplay and clean-restart validation\n")
    gate.write_json(folia / "provenance.json", {
        "raw_candidate": True, "scope": "native Folia gameplay and clean-restart validation",
        "candidate_sha256": raw_hash, "staged_sha256": raw_hash, "core_sha256": core_hash,
        "core_source": gate.CORE_SOURCE, "addon_source": SOURCE, "minecraft": "26.3",
        "server_sha256": "c" * 64, "server_build": 10, "server_url": "https://fill-data.papermc.io/fixture.jar",
    })
    for boot, restart in (("seed", False), ("restart", True)):
        write(folia / f"{boot}.log", folia_log(restart))
        write(folia / f"{boot}-clients.log", "NATIVE_CLIENT_LOGIN TinkerProbeA\nNATIVE_CLIENT_LOGIN TinkerProbeB\n")
    return admission


class FakeGitHub:
    def __init__(self, admission):
        self.run, self.jobs, self.artifacts = metadata()
        for key, name in gate.artifact_names(VERSION).items():
            row = next(row for row in self.artifacts if row["name"] == name)
            row.update(admission["artifacts"][key])
        self.head = SOURCE
        self.tag = None
        self.release = None
        self.writes = []
        self.fail_tag = False
        self.corrupt_upload = False

    def get(self, path, absent=False):
        if path == "git/ref/heads/master":
            return {"object": {"sha": self.head}}
        if path == f"git/ref/tags/v{VERSION}":
            return self.tag
        if path == f"releases/tags/v{VERSION}" or path == "releases/900":
            return copy.deepcopy(self.release)
        if path == f"actions/runs/{RUN}":
            return self.run
        raise AssertionError(path)

    def collection(self, path, key):
        return self.jobs if key == "jobs" else self.artifacts

    def request(self, method, path, value=None, binary=None):
        self.writes.append((method, path, value))
        if (method, path) == ("POST", "git/refs"):
            if self.fail_tag:
                raise gate.GateError("GitHub POST git/refs returned HTTP 422")
            self.tag = {"ref": value["ref"], "object": {"sha": value["sha"]}}
            return self.tag
        if (method, path) == ("POST", "releases"):
            self.release = {**value, "id": 900, "assets": []}
            return self.release
        if (method, path) == ("POST", "releases/900/assets"):
            asset = {"name": binary.name, "size": binary.stat().st_size, "state": "uploaded",
                     "digest": "sha256:" + ("0" * 64 if self.corrupt_upload else gate.digest(binary))}
            self.release["assets"].append(asset)
            return asset
        if (method, path) == ("PATCH", "releases/900"):
            self.release.update(value)
            return self.release
        raise AssertionError((method, path))


class RunAdmissionTests(unittest.TestCase):
    def test_exact_source_admits_all_required_jobs_and_artifacts(self):
        run, jobs, artifacts = metadata()
        result = gate.validate_run(run, jobs, artifacts, SOURCE, RUN, VERSION)
        self.assertEqual(set(gate.REQUIRED_JOBS), set(result["jobs"]))
        self.assertEqual(7, len(result["artifacts"]))

    def test_pr_dispatch_feature_branch_old_source_or_foreign_workflow_cannot_admit(self):
        changes = (("event", "pull_request"), ("event", "workflow_dispatch"), ("head_branch", "feature"),
                   ("head_sha", "b" * 40), ("conclusion", "failure"), ("status", "in_progress"),
                   ("path", ".github/workflows/publish-release.yml"), ("name", "Other build"),
                   ("head_repository", {"full_name": "someone/else"}))
        for key, value in changes:
            with self.subTest(key=key, value=value):
                run, jobs, artifacts = metadata()
                run[key] = value
                with self.assertRaises(gate.GateError):
                    gate.validate_run(run, jobs, artifacts, SOURCE, RUN, VERSION)

    def test_every_native_or_build_job_must_exist_succeed_and_match_source(self):
        for index in range(len(gate.REQUIRED_JOBS)):
            for alteration in ("missing", "duplicate", "skipped", "old_source"):
                with self.subTest(job=index, alteration=alteration):
                    run, jobs, artifacts = metadata()
                    if alteration == "missing":
                        jobs.pop(index)
                    elif alteration == "duplicate":
                        jobs.append(copy.deepcopy(jobs[index]))
                    elif alteration == "skipped":
                        jobs[index]["conclusion"] = "skipped"
                    else:
                        jobs[index]["head_sha"] = "b" * 40
                    with self.assertRaises(gate.GateError):
                        gate.validate_run(run, jobs, artifacts, SOURCE, RUN, VERSION)

    def test_artifact_absence_duplicate_expiry_or_other_run_fails(self):
        for index in range(7):
            for alteration in ("missing", "duplicate", "expired", "other_run", "no_digest"):
                with self.subTest(artifact=index, alteration=alteration):
                    run, jobs, artifacts = metadata()
                    if alteration == "missing":
                        artifacts.pop(index)
                    elif alteration == "duplicate":
                        artifacts.append(copy.deepcopy(artifacts[index]))
                    elif alteration == "expired":
                        artifacts[index]["expired"] = True
                    elif alteration == "other_run":
                        artifacts[index]["workflow_run"]["id"] += 1
                    else:
                        artifacts[index]["digest"] = None
                    with self.assertRaises(gate.GateError):
                        gate.validate_run(run, jobs, artifacts, SOURCE, RUN, VERSION)

    def test_historical_versions_are_not_reusable(self):
        for version in ("2.0.7", "2.0.6", "1.9.9", "2.0.8-SNAPSHOT", "../../2.0.8"):
            with self.subTest(version=version), self.assertRaises(gate.GateError):
                gate.version_parts(version)

    def test_only_master_manual_dispatch_and_explicit_true_can_write(self):
        good = {"GITHUB_EVENT_NAME": "workflow_dispatch", "GITHUB_REF": "refs/heads/master",
                "GITHUB_REPOSITORY": gate.REPOSITORY, "GITHUB_SHA": SOURCE, "RELEASE_PUBLISH": "true"}
        with patch.dict(os.environ, good, clear=True):
            gate.dispatch_context(SOURCE, publish=True)
        for key, value in (("GITHUB_EVENT_NAME", "push"), ("GITHUB_REF", "refs/tags/v2.0.8"),
                           ("GITHUB_REPOSITORY", "fork/repo"), ("GITHUB_SHA", "b" * 40),
                           ("RELEASE_PUBLISH", "false")):
            with self.subTest(key=key), patch.dict(os.environ, {**good, key: value}, clear=True):
                with self.assertRaises(gate.GateError):
                    gate.dispatch_context(SOURCE, publish=True)

    def test_only_404_means_absent_not_rate_limit_or_permission_failure(self):
        with patch.dict(os.environ, {"GH_TOKEN": "test-only-placeholder"}):
            api = gate.GitHub()
            for code in (403, 429, 500):
                failure = urllib.error.HTTPError("https://api.github.com/", code, "test", {}, None)
                with self.subTest(code=code), patch("urllib.request.urlopen", side_effect=failure):
                    with self.assertRaises(gate.GateError):
                        api.get("releases/tags/v2.0.8", absent=True)
            failure = urllib.error.HTTPError("https://api.github.com/", 404, "test", {}, None)
            with patch("urllib.request.urlopen", side_effect=failure):
                self.assertIsNone(api.get("releases/tags/v2.0.8", absent=True))


class EvidenceTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name)
        self.evidence = self.base / "evidence"
        self.stage = self.base / "stage"
        self.admission = evidence(self.evidence)

    def verify(self):
        return gate.verify_evidence(self.admission, self.evidence, self.stage)

    def test_complete_receipts_preserve_raw_jar_and_prepare_only_three_files(self):
        original = (self.evidence / "raw/SF_SlimeTinker2.0.8.jar").read_bytes()
        result = self.verify()
        self.assertEqual(original, (self.stage / "SF_SlimeTinker2.0.8.jar").read_bytes())
        self.assertEqual(3, len(list(self.stage.iterdir())))
        self.assertEqual({api: 7 for api in gate.API_VERSIONS}, result["junit_tests"])
        gate.verify_stage(self.stage, SOURCE, RUN, VERSION)

    def test_any_failed_or_skipped_junit_lane_blocks(self):
        for key in ("failures", "errors", "skipped"):
            report = self.evidence / f"build/tests-{gate.API_VERSIONS[0]}/TEST-Contract.xml"
            write(report, f'<testsuite tests="7" {key}="1"/>')
            with self.subTest(key=key), self.assertRaises(gate.GateError):
                self.verify()

    def test_changed_raw_jar_or_stale_build_source_blocks(self):
        write(self.evidence / "build/source-commit.txt", "b" * 40)
        with self.assertRaisesRegex(gate.GateError, "stale source"):
            self.verify()
        write(self.evidence / "build/source-commit.txt", SOURCE)
        with (self.evidence / "raw/SF_SlimeTinker2.0.8.jar").open("ab") as output:
            output.write(b"changed")
        with self.assertRaisesRegex(gate.GateError, "build hash"):
            self.verify()

    def test_paper_all_three_lanes_need_restart_and_old_tool_replay(self):
        for minecraft in gate.PAPER_VERSIONS:
            log = self.evidence / f"paper-{minecraft}/smoke/second.normalized.log"
            old = log.read_text()
            write(log, old.replace("Stopping server", ""))
            with self.subTest(minecraft=minecraft), self.assertRaises(gate.GateError):
                self.verify()
            write(log, old)
        (self.evidence / "paper-26.3/recovery/replay.log").unlink()
        with self.assertRaises(OSError):
            self.verify()

    def test_paper_old_source_or_different_core_hash_cannot_be_reused(self):
        receipt = self.evidence / "paper-26.2/source.txt"
        write(receipt, receipt.read_text().replace(SOURCE, "b" * 40))
        with self.assertRaisesRegex(gate.GateError, "source receipt"):
            self.verify()

    def test_experimental_patched_or_foreign_folia_provenance_blocks(self):
        path = self.evidence / "folia/provenance.json"
        original = gate.read_json(path)
        for key, value in (("raw_candidate", False), ("scope", "experimental descriptor-only"),
                           ("staged_sha256", "0" * 64), ("core_source", "0" * 40),
                           ("addon_source", "0" * 40), ("minecraft", "26.2")):
            gate.write_json(path, {**original, key: value})
            with self.subTest(key=key), self.assertRaises(gate.GateError):
                self.verify()

    def test_every_folia_boot_requires_each_behavior_receipt(self):
        markers = ("TINKER_FOLIA_PLAYER_PASS", "TINKER_FOLIA_LAPIS_DROPS_PASS", "TINKER_FOLIA_MODIFIER_CONSERVATION_PASS",
                   "TINKER_FOLIA_SMELTERY_PASS", "TINKER_FOLIA_ENTITY_SWAP_PASS",
                   "TINKER_FOLIA_METRICS_PASS", "TINKER_FOLIA_TEMPORARY_RECOVERY_PASS",
                   "TINKER_FOLIA_TEMPORARY_UNLOAD_PASS", "DOCTOR_MONITOR_VERIFIED")
        for boot in ("seed", "restart"):
            path = self.evidence / f"folia/{boot}.log"
            original = path.read_text()
            for marker in markers:
                write(path, original.replace(marker, "MISSING_RECEIPT", 1))
                with self.subTest(boot=boot, marker=marker), self.assertRaises(gate.GateError):
                    self.verify()
            write(path, original)

    def test_two_duplicate_players_or_missing_restart_continuity_blocks(self):
        path = self.evidence / "folia/restart.log"
        original = path.read_text()
        for replacement in (PLAYER_A, "33333333-3333-3333-8333-333333333333"):
            write(path, original.replace(PLAYER_B, replacement))
            with self.subTest(replacement=replacement), self.assertRaises(gate.GateError):
                self.verify()

    def test_lapis_receipt_counts_cannot_hide_a_missing_player(self):
        for boot in ("seed", "restart"):
            path = self.evidence / f"folia/{boot}.log"
            original = path.read_text()
            for replacement in (PLAYER_A, "33333333-3333-3333-8333-333333333333"):
                write(path, original.replace(f"LAPIS_DROPS_PASS {PLAYER_B}", f"LAPIS_DROPS_PASS {replacement}"))
                with self.subTest(boot=boot, replacement=replacement), self.assertRaisesRegex(gate.GateError, "both verified players"):
                    self.verify()
            write(path, original)

    def test_counts_cannot_hide_missing_swap_mode_or_temporary_region(self):
        path = self.evidence / "folia/seed.log"
        original = path.read_text()
        for before, after in (("ENTITY_SWAP_PASS CANCEL_RETURN ", "ENTITY_SWAP_PASS ACCEPT "),
                              ("TEMPORARY_RECOVERY_PASS index=2", "TEMPORARY_RECOVERY_PASS index=1"),
                              ("TEMPORARY_UNLOAD_PASS index=2", "TEMPORARY_UNLOAD_PASS index=1"),
                              ("all_inventory_native_bytes_preserved=true", "all_inventory_native_bytes_preserved=false")):
            write(path, original.replace(before, after))
            with self.subTest(before=before), self.assertRaises(gate.GateError):
                self.verify()

    def test_native_failure_receipt_wins_over_pass(self):
        write(self.evidence / "folia/FAIL.txt", "later failure")
        with self.assertRaisesRegex(gate.GateError, "failure receipt"):
            self.verify()

    def test_native_scheduler_or_shutdown_exception_blocks_even_with_all_receipts(self):
        for boot in ("seed", "restart"):
            path = self.evidence / f"folia/{boot}.log"
            original = path.read_text()
            for error in RUNTIME_ERRORS:
                write(path, original + "[12:34:56 ERROR]: " + error + "\n")
                with self.subTest(boot=boot, error=error), self.assertRaisesRegex(gate.GateError, "runtime failure"):
                    self.verify()
            write(path, original)

    def test_paper_scheduler_exception_also_blocks_publication(self):
        path = self.evidence / "paper-26.3/smoke/second.normalized.log"
        write(path, path.read_text() + "Task #127 for SlimeTinker v2.0.8 generated an exception\n")
        with self.assertRaisesRegex(gate.GateError, "runtime failure"):
            self.verify()

    def test_java22_preview_and_embedded_core_or_probe_block(self):
        for name, payload in (("Example.class", b"\xca\xfe\xba\xbe" + struct.pack(">HH", 0, 66)),
                              ("Example.class", b"\xca\xfe\xba\xbe" + struct.pack(">HH", 65535, 65)),
                              ("io/github/thebusybiscuit/slimefun4/Core.class", b"x"),
                              ("io/github/wickidcow/validation/Probe.class", b"x")):
            jar = self.base / "invalid.jar"
            make_jar(jar, extra={name: payload})
            with self.subTest(name=name, payload=payload), self.assertRaises(gate.GateError):
                gate.verify_jar(jar, VERSION)

    def test_missing_folia_admission_or_wrong_jar_version_blocks(self):
        for version, folia in (("2.0.7", "true"), (VERSION, "false")):
            jar = self.base / "invalid.jar"
            make_jar(jar, version=version, folia=folia)
            with self.subTest(version=version, folia=folia), self.assertRaises(gate.GateError):
                gate.verify_jar(jar, VERSION)

    def test_success_creates_fresh_tag_and_verifies_draft_assets_before_finalizing(self):
        receipt = self.verify()
        api = FakeGitHub(receipt)
        notes = self.base / "notes.md"
        write(notes, "New reviewed release")
        published = gate.publish_new(api, self.stage, notes, SOURCE, RUN, VERSION)
        self.assertFalse(published["draft"])
        self.assertEqual(("POST", "git/refs", {"ref": "refs/tags/v2.0.8", "sha": SOURCE}), api.writes[0])
        self.assertEqual(("PATCH", "releases/900", {"draft": False}), api.writes[-1])
        self.assertEqual(3, len(published["assets"]))

    def test_existing_release_tag_or_master_advance_never_writes(self):
        receipt = self.verify()
        notes = self.base / "notes.md"
        write(notes, "New reviewed release")
        for blocked in ("tag", "release", "head"):
            api = FakeGitHub(receipt)
            setattr(api, blocked, "b" * 40 if blocked == "head" else {"existing": True})
            with self.subTest(blocked=blocked), self.assertRaises(gate.GateError):
                gate.publish_new(api, self.stage, notes, SOURCE, RUN, VERSION)
            self.assertEqual([], api.writes)

    def test_tag_creation_race_or_bad_server_digest_never_publishes(self):
        receipt = self.verify()
        notes = self.base / "notes.md"
        write(notes, "New reviewed release")
        for failure in ("fail_tag", "corrupt_upload"):
            api = FakeGitHub(receipt)
            setattr(api, failure, True)
            with self.subTest(failure=failure), self.assertRaises(gate.GateError):
                gate.publish_new(api, self.stage, notes, SOURCE, RUN, VERSION)
            self.assertFalse(any(method == "PATCH" for method, _, _ in api.writes))

    def test_prepared_artifact_tampering_blocks_before_any_write(self):
        receipt = self.verify()
        api = FakeGitHub(receipt)
        with (self.stage / receipt["jar_name"]).open("ab") as output:
            output.write(b"tampered")
        with self.assertRaises(gate.GateError):
            gate.publish_new(api, self.stage, self.base / "irrelevant-notes.md", SOURCE, RUN, VERSION)
        self.assertEqual([], api.writes)


class WorkflowPolicyTests(unittest.TestCase):
    def test_new_publisher_is_opt_in_master_only_and_has_separate_read_only_admission(self):
        workflow = (ROOT / ".github/workflows/publish-release.yml").read_text()
        triggers = workflow.split("permissions:", 1)[0]
        self.assertIn("  workflow_dispatch:", triggers)
        self.assertNotIn("  push:", triggers)
        self.assertNotIn("  pull_request:", triggers)
        self.assertIn("        default: false\n        type: boolean", triggers)
        validation, publication = workflow.split("\n  publish:\n", 1)
        self.assertNotIn("contents: write", validation)
        self.assertIn("needs: validate", publication)
        self.assertIn("inputs.publish == true", publication)
        self.assertIn("github.ref == 'refs/heads/master'", publication)
        self.assertIn("contents: write", publication)
        self.assertNotIn("mvn ", publication)
        self.assertNotIn("--clobber", workflow)
        self.assertEqual(8, workflow.count("digest-mismatch: error"))


class NativeRuntimeGuardTests(unittest.TestCase):
    def test_native_harness_rejects_each_exception_after_pass(self):
        for error in RUNTIME_ERRORS:
            with self.subTest(error=error), self.assertRaisesRegex(RuntimeError, "runtime ownership or plugin error"):
                PROBE.require_clean_runtime(folia_log(False) + error + "\n")

    def test_deliberate_partial_swap_warning_is_not_a_runtime_failure(self):
        output = (folia_log(False) + "[WARN]: [SlimeTinker] Mixed Metal swap stopped after a partial move: "
                  "the second move and guarded return were refused, or an entity moved away. "
                  "No forced return was attempted.\n")
        PROBE.require_clean_runtime(output)
        self.assertIsNone(gate.RUNTIME_FAILURE.search(output))


if __name__ == "__main__":
    unittest.main()
