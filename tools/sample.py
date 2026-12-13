"""Package an offline VSIX command fixture for the mobile importer."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
root=Path(__file__).resolve().parent.parent
source=root/'samples/hello-mobile'
dest=root/'build/test-output/hello-mobile.vsix'
dest.parent.mkdir(exist_ok=True,parents=True)
with ZipFile(dest,'w',ZIP_DEFLATED) as z:
    for p in ('extension/package.json','extension/main.js'):z.write(source/p,p)
