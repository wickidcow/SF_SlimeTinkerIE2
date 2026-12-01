"""Release 2.0.8 is not a Folia port. Reject any unreviewed descriptor opt-in."""
import re
import sys
import zipfile

def verify(jar):
    with zipfile.ZipFile(jar) as z:
        if z.testzip() is not None or z.namelist().count('plugin.yml') != 1:
            raise ValueError('Invalid plugin archive')
        if 'paper-plugin.yml' in z.namelist():
            raise ValueError('Unexpected second plugin descriptor')
        descriptor = z.read('plugin.yml').decode('utf-8')
        if not re.search(r'^name:\s*SlimeTinker\s*$', descriptor, re.M):
            raise ValueError('Wrong plugin identity')
        if not re.search(r'^version:\s*[\x27\x22]?2\.0\.8[\x27\x22]?\s*$', descriptor, re.M):
            raise ValueError('Wrong release version')
        if re.search(r"(?im)^\s*['\x22]?folia-supported['\x22]?\s*:", descriptor):
            raise ValueError('Folia opt-in requires a separate region-safe implementation')
    print('PASS: exact 2.0.8 descriptor retains unsupported Folia boundary')

if __name__ == '__main__':
    verify(sys.argv[1])
