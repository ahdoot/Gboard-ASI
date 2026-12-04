"""Make a normal edit end attached dictation before dispatch. Input is the signed 0.36 APK."""
import argparse
import hashlib
from pathlib import Path
import struct
import tempfile
import zipfile

from build import compile_java, once, package_update, run

BASE = '799c6c2b5bc2f0c359d6e3ec5610d1143ab083e99346297e27deeba991bbdcf7'
SIGNATURE = '.method public final aw(Loas;)Z\n'
HOOK = """    move-object/from16 v1, p1
    iget-object v2, v1, Loas;->u:Landroid/view/KeyEvent;
    move-object/from16 v1, p0
    invoke-static {v1, v0, v2}, Llocal/gboard/asi/ManualEdit;->beforeKey(Landroid/inputmethodservice/InputMethodService;ILandroid/view/KeyEvent;)Z
    move-result v1
    if-eqz v1, :asi_native_key
    return v1
    :asi_native_key
"""


def patch(service):
    start = service.index(SIGNATURE)
    end = service.index('.end method', start)
    key = '    invoke-virtual/range {p1 .. p1}, Loas;->a()I\n\n    move-result v0\n'
    method = once(service[start:end], key, key + '\n' + HOOK)
    if method.index(':asi_native_key') > method.index('Llocal/gboard/asi/NumericBackspace;->repeat'):
        raise ValueError('Manual edit must precede all native and held-key editing')
    return service[:start] + method + service[end:]


def build(args):
    with args.base.open('rb') as f:
        if hashlib.file_digest(f, 'sha256').hexdigest() != BASE:
            raise ValueError('Expected the signed Gboard ASI 0.36 APK')
    if args.out.exists():
        raise ValueError('Choose a new output path')
    with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(args.base) as base:
        work = Path(temp)
        compile_java(args, work)
        mini, decoded, updated = work/'service.zip', work/'decoded', work/'updated.zip'
        with zipfile.ZipFile(mini, 'w') as z:
            z.writestr('classes.dex', base.read('classes2.dex'))
        tool = ['java', '-Xmx1400m', '-jar', args.apktool]
        run(*tool, 'd', '-r', '-j', '2', '-o', decoded, mini)
        p = decoded / 'smali/pbb.smali'
        p.write_text(patch(p.read_text()))
        run(*tool, 'b', '-j', '2', '-o', updated, decoded)
        with zipfile.ZipFile(updated, 'a') as z:
            z.write(work/'classes.dex', 'classes2.dex')
        manifest = once(base.read('AndroidManifest.xml'), struct.pack('<HBBI', 8, 0, 16, 176071805),
                        struct.pack('<HBBI', 8, 0, 16, 176071806))
        manifest = once(manifest, '18.6.3-asi0.36'.encode('utf-16le'), '18.6.3-asi0.37'.encode('utf-16le'))
        package_update(args, work, base, updated, manifest, {'classes2.dex':'classes.dex', 'classes11.dex':'classes2.dex'})


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('base', 'out', 'tools', 'apktool', 'android-jar', 'keystore'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--ecj', type=Path)
    build(parser.parse_args())
