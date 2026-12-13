"""Check that the ARM64 ELF exposes every native method declared by Android."""
import pathlib, re, subprocess
root=pathlib.Path(__file__).resolve().parent.parent
import sys
lib=pathlib.Path(sys.argv[1]) if len(sys.argv)>1 else root/'target/debug/librscode_mobile.so'
header=lib.read_bytes()[:20]
assert header[:5]==b'\x7fELF\x02' and header[18:20]==b'\xb7\0', 'not ELF64 AArch64'
symbols=subprocess.check_output(['readelf','--dyn-syms','--wide',str(lib)],text=True)
needed=set()
for source in (root/'app').glob('*.java'):
    methods=re.findall(r'\bnative\s+[\w\[\]]+\s+(\w+)\s*\(',source.read_text())
    needed.update('Java_dev_rscode_mobile_'+source.stem+'_'+method for method in methods)
actual=set(re.findall(r'\bJava_dev_rscode_mobile_\w+',symbols))
if not needed or needed!=actual:raise SystemExit(f'unresolved JNI: {needed-actual}, unexpected: {actual-needed}')
print('ARM64 JNI exports checked:',', '.join(sorted(needed)))
