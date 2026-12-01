import json, pathlib, subprocess, hashlib
from pathlib import Path
root=Path('ryken')
data=json.loads(Path('validation/ryken-precommit/patch.json').read_text())
def git(*args):
    return subprocess.check_output(['git','-C',str(root),*args],text=True).strip()
assert git('rev-parse','HEAD')==data['base']
assert not git('status','--porcelain')
for f in data['files']:
    p=root/f['path']
    assert git('hash-object',f['path'])==f['original_blob'],f['path']
    p.write_bytes(f['content'].encode('utf-8'))
assert set(git('diff','--name-only').splitlines())=={f['path'] for f in data['files']}
subprocess.run(['git','-C',str(root),'diff','--check'],check=True)
out=Path('precommit-evidence');out.mkdir()
(out/'source.json').write_text(json.dumps({'base':data['base'],'files':[{ 'path':f['path'],'sha256':hashlib.sha256((root/f['path']).read_bytes()).hexdigest()} for f in data['files']]},indent=2))
(out/'candidate.diff').write_bytes(subprocess.check_output(['git','-C',str(root),'diff','--binary']))
