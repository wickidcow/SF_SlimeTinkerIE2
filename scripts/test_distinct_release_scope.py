"""Fail closed on changes to the distinct release scope and required gates."""
import tempfile
import unittest
import zipfile
from pathlib import Path
from verify_platform_scope import verify

ROOT=Path(__file__).resolve().parents[1]
class ReleaseScopeTests(unittest.TestCase):
    def test_descriptor_boundary(self):
        with tempfile.TemporaryDirectory() as d:
            jar=Path(d)/'test.jar'
            for value in ('', 'folia-supported: true\n', 'folia-supported: false\n', '"folia-supported": true\n'):
                with zipfile.ZipFile(jar,'w') as z:
                    z.writestr('plugin.yml','name: SlimeTinker\nversion: 2.0.8\n'+value)
                if value:
                    with self.assertRaises(ValueError):
                        verify(jar)
                else:
                    verify(jar)

    def test_required_gates(self):
        workflow=(ROOT/'.github/workflows/build.yml').read_text()
        publish=workflow.split('\n  publish-v2-0-8:\n',1)[1].split('\n  publish:\n',1)[0]
        for required in ('needs: [build, native-core, native-paper, platform-scope]',
                         "github.event_name == 'push' && github.ref == 'refs/heads/master'",
                         '[release-slimetinker-2.0.8]', 'HTTP 404', '--verify-tag',
                         'python3 scripts/verify_platform_scope.py "$JAR"',
                         'cmp "$JAR" "verified-release/$OUTPUT_NAME"',
                         'git/ref/heads/master', 'build-evidence/source-commit.txt'):
            self.assertIn(required,publish)
        self.assertNotIn('--clobber',publish)
        self.assertIn('family: [purpur, folia]',workflow)
        self.assertIn('tests/native-recovery/verify_folia_rejection.py',workflow)
        self.assertIn('if: false',workflow.split('\n  publish:\n',1)[1])
