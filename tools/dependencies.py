"""Fetch and verify the Java libraries. No APK compilation or publishing."""
from pathlib import Path
import sys,hashlib,urllib.request
repo=Path(__file__).resolve().parent.parent
folder=Path(sys.argv[1]) if len(sys.argv)>1 else repo.parent/'jars'
folder.mkdir(parents=True,exist_ok=True)
for line in (repo/'git-deps.txt').read_text().splitlines():
    if not line or line.startswith('#'):continue
    expected,url=line.split()
    dest=folder/Path(url).name
    if dest.exists():data=dest.read_bytes()
    else:
        with urllib.request.urlopen('https://repo.maven.apache.org/maven2/'+url,timeout=40) as r:data=r.read(16*1024*1024)
    if hashlib.sha256(data).hexdigest()!=expected:raise SystemExit(f'Invalid digest: {dest.name}')
    if not dest.exists():dest.write_bytes(data)
    print('verified',dest.name)
