"""Append DEX, ELF and resource bundles to aapt2's unsigned test archive."""
from pathlib import Path
import zipfile,os,sys,struct
base=Path(__file__).resolve().parent.parent
build=base/'build/test-apk'
lib=Path(sys.argv[1]); jars=Path(os.environ.get('DEPS',base.parent/'jars'))
with lib.open('rb') as f:
    header=f.read(64)
    if header[:5]!=b'\x7fELF\x02' or header[18:20]!=b'\xb7\0': raise SystemExit('not ARM64 ELF')
    f.seek(struct.unpack_from('<Q',header,32)[0]);size,count=struct.unpack_from('<HH',header,54)
    for _ in range(count):
        ph=f.read(size)
        if struct.unpack_from('<I',ph)[0]==1 and struct.unpack_from('<Q',ph,48)[0]<16384:raise SystemExit('native library lacks 16 KiB alignment')
with zipfile.ZipFile(build/'unsigned.apk','a',zipfile.ZIP_DEFLATED) as apk:
    if not (build/'dex/classes.dex').is_file():raise SystemExit('No DEX output')
    for dex in sorted((build/'dex').glob('classes*.dex')):apk.write(dex,dex.name)
    apk.write(lib,'lib/arm64-v8a/librscode_mobile.so')
    for path in sorted(jars.glob('*.jar')):
        with zipfile.ZipFile(path) as jar:
            for name in jar.namelist():
                if name.startswith('org/eclipse/jgit/') and name.endswith('.properties'):apk.writestr(name,jar.read(name))
                if name.startswith('META-INF/') and Path(name).name.lower().startswith(('license','notice','about')) and not name.endswith('/'):
                    apk.writestr('assets/licenses/'+path.stem+'/'+name,jar.read(name))
    for file in ('NOTICE.txt','LICENSE.txt','vendor/onig/LICENSE.md','git-deps.txt'):
        apk.write(base/file,'assets/licenses/'+file)
    if (base/'build/licenses').exists():
        for p in sorted((base/'build/licenses').rglob('*')):
            if p.is_file():apk.write(p,'assets/licenses/'+str(p.relative_to(base/'build/licenses')))
with zipfile.ZipFile(build/'unsigned.apk') as apk:
    if apk.testzip() or len(set(apk.namelist()))!=len(apk.namelist()): raise SystemExit('APK archive check failed')
