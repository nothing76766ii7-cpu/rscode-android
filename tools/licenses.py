"""Collect vendored dependency notices for the Android artifact."""
import json,pathlib,subprocess,shutil
root=pathlib.Path(__file__).resolve().parent.parent
metadata=json.loads(subprocess.check_output(['cargo','metadata','--locked','--format-version','1','--filter-platform','aarch64-linux-android'],cwd=root))
out=root/'build/licenses/rust'
out.mkdir(parents=True,exist_ok=True)
lines=[]
for pkg in metadata['packages']:
    if not pkg['source']:continue
    src=pathlib.Path(pkg['manifest_path']).parent
    name=pkg['name']+'-'+pkg['version']
    lines.append(name+' '+str(pkg.get('license'))+' '+str(pkg.get('repository')))
    for p in src.rglob('*'):
        if p.name.upper().startswith(('LICENSE','COPYING','NOTICE','UNLICENSE')) and p.is_file() and not p.is_symlink():
            dest=out/name/p.relative_to(src);dest.parent.mkdir(exist_ok=True,parents=True);shutil.copyfile(p,dest)
(out/'DEPENDENCIES.txt').write_text('\n'.join(sorted(lines))+'\n')
