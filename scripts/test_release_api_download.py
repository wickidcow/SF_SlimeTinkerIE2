"""Offline behavioral tests of the real pinned download function."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "scripts/install_release_apis.sh").read_text()
FUNCTION = SOURCE[SOURCE.index("fetch_checked() ("):SOURCE.index("\nfetch_checked '")]

class PinnedDownloadTest(unittest.TestCase):
    def exercise(self, responses, expected_digest=None):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            output = root / "api.jar"
            output.write_bytes(b"previous-good")
            mock = root / "curl"
            mock.write_text("""#!/usr/bin/env python3
import json, os, sys
from pathlib import Path
root = Path(os.environ["MOCK_ROOT"])
calls = root / "calls"
previous = calls.read_text().splitlines() if calls.exists() else []
args = sys.argv[1:]
url = next(a for a in args if a.startswith("https://"))
with calls.open("a") as f:
    f.write(url + "\\n")
responses = json.loads(os.environ["MOCK_RESPONSES"])
status, http, body = responses[min(len(previous), len(responses)-1)]
Path(args[args.index("-o")+1]).write_text(body)
print(http, end="")
sys.exit(status)
""")
            mock.chmod(0o755)
            sleep = root / "sleep"
            sleep.write_text("#!/bin/sh\nexit 0\n")
            sleep.chmod(0o755)
            import json
            env = {**os.environ, "PATH": str(root)+":"+os.environ["PATH"],
                   "MOCK_ROOT": d, "MOCK_RESPONSES": json.dumps(responses)}
            expected_digest = expected_digest or hashlib.sha256(b"verified").hexdigest()
            result = subprocess.run(["bash", "-c", "set -euo pipefail\n"+FUNCTION+
                '\nfetch_checked "$1" "$2" "$3"', "test", "https://example.invalid/pinned.jar",
                str(output), expected_digest], env=env, capture_output=True, text=True, timeout=10)
            calls = (root / "calls").read_text().splitlines()
            self.assertTrue(all(url == "https://example.invalid/pinned.jar" for url in calls))
            self.assertEqual([], list(root.glob("*.partial.*")))
            return result.returncode, output.read_bytes(), len(calls)

    def test_expired_redirect_recovers_same_url(self):
        self.assertEqual((0,b"verified",2), self.exercise([(22,"618","expired"),(0,"200","verified")]))

    def test_transport_failure_recovers(self):
        self.assertEqual((0,b"verified",2), self.exercise([(56,"000","partial"),(0,"200","verified")]))

    def test_rate_limit_retries_bounded(self):
        self.assertEqual((22,b"previous-good",3), self.exercise([(22,"429","rate limit")]))

    def test_not_found_and_forbidden_fail_immediately(self):
        for http in ("403","404"):
            self.assertEqual((22,b"previous-good",1), self.exercise([(22,http,"error")]))

    def test_checksum_mismatch_never_replaces_or_retries(self):
        self.assertEqual((1,b"previous-good",1), self.exercise([(0,"200","corrupt")]))

if __name__ == "__main__":
    unittest.main()
