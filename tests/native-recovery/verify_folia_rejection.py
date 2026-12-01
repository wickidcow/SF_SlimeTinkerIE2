"""Native negative control: unsupported Folia must not execute any SlimeTinker task."""
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time

server, core, addon, root = [Path(p).resolve() for p in sys.argv[1:]]
root.mkdir(parents=True, exist_ok=False)
plugins=root/'plugins'
plugins.mkdir()
shutil.copyfile(server,root/'server.jar')
shutil.copyfile(core,plugins/'Slimefun.jar')
shutil.copyfile(addon,plugins/'SlimeTinker.jar')
(plugins/'bStats').mkdir()
(plugins/'bStats/config.yml').write_text('enabled: false\n')
(root/'eula.txt').write_text('eula=true\n')
(root/'server.properties').write_text('online-mode=false\nserver-ip=127.0.0.1\nserver-port=0\nlevel-name=folia-scope\nlevel-type=minecraft:flat\ngenerate-structures=false\nview-distance=2\nsimulation-distance=2\npause-when-empty-seconds=-1\n')
log=root/'server.log'
with log.open('w',encoding='utf-8') as out:
    p=subprocess.Popen(['java','-Xms512M','-Xmx2G','-Dterminal.jline=false','-Dterminal.ansi=false','-jar','server.jar','--nogui'],cwd=root,stdin=subprocess.PIPE,stdout=out,stderr=subprocess.STDOUT,text=True)
    try:
        deadline=time.monotonic()+300
        while time.monotonic()<deadline:
            if p.poll() is not None:
                raise RuntimeError('Folia stopped before startup')
            if 'Done (' in log.read_text(errors='replace'):
                break
            time.sleep(1)
        else:
            raise RuntimeError('Folia startup timeout')
        p.stdin.write('stop\n');p.stdin.flush()
        if p.wait(timeout=100)!=0:
            raise RuntimeError('Folia shutdown failure')
    finally:
        if p.poll() is None:
            p.kill();p.wait(timeout=15)
text=log.read_text(errors='replace')
if not re.search(r'Enabling Slimefun v4\.1\.82',text):
    raise RuntimeError('Required core did not enable')
if not re.search(r'(?im)^.*SlimeTinker.*(?:not marked as supporting Folia|does not support Folia|not support Folia).*$',text):
    raise RuntimeError('Missing explicit unsupported-Folia rejection')
if re.search(r'Enabling SlimeTinker|Loading SlimeTinker IE2|Error occurred while enabling SlimeTinker',text):
    raise RuntimeError('Unsupported addon reached enable path')
if 'Stopping server' not in text:
    raise RuntimeError('No clean shutdown')
(root/'PASS.txt').write_text('Folia 26.3 explicitly rejected the exact unsupported SlimeTinker candidate before enable. Not Folia compatibility.\n')
