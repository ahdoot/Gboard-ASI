"""Stop dictation when the originating app submits the message. Input is signed 0.34."""
import argparse
import hashlib
from pathlib import Path
import re
import struct
import tempfile
import zipfile

from build import compile_java, once, package_update, run

BASE = '8bef68d7f4848f2a5a96ee64ea90a8d65ccbbe7ff082a30e385742a263fee40b'
FOCUS = 'Llocal/gboard/asi/FocusGrace;'
IME = 'Landroid/inputmethodservice/InputMethodService;'
CONNECTION = 'Landroid/view/inputmethod/InputConnection;'


def patch(decoded):
    host = decoded / 'smali_classes2/local/gboard/asi/AsiVoice.smali'
    s = host.read_text()
    before = '    invoke-static {p0}, ' + FOCUS + '->skipSelection(' + IME + ')Z'
    host.write_text(once(s, before, '    invoke-static {p0, p3, p4}, ' + FOCUS
                         + '->selectionChanged(' + IME + 'II)V\n' + before))
    for name, count in [('oca', 6), ('mva', 1)]:
        path = decoded / 'smali' / (name + '.smali')
        target = '}, ' + CONNECTION + '->performEditorAction(I)Z'
        result, n = re.subn(r'    invoke-interface (\{p0, [pv]\d+' + re.escape(target) + ')',
                            lambda m: '    invoke-static ' + m[1].replace(target, '}, ' + FOCUS
                            + '->performAction(' + CONNECTION + 'I)Z'), path.read_text())
        if n != count:
            raise ValueError('Unexpected number of editor action calls in ' + name)
        path.write_text(result)


def build(args):
    with args.base.open('rb') as source:
        if hashlib.file_digest(source, 'sha256').hexdigest() != BASE:
            raise ValueError('Expected the signed Gboard ASI 0.34 APK')
    if args.out.exists():
        raise ValueError('Choose a fresh output path')
    with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(args.base) as base:
        work = Path(temp)
        compile_java(args, work)
        tool = ['java', '-Xmx1400m', '-jar', args.apktool]
        mini, decoded, patched = work/'host.zip', work/'host', work/'patched.zip'
        mapping = {'classes3.dex': 'classes.dex', 'classes6.dex': 'classes2.dex'}
        with zipfile.ZipFile(mini, 'w') as z:
            for src, dest in mapping.items():
                z.writestr(dest, base.read(src))
        run(*tool, 'd', '-r', '-j', '2', '-o', decoded, mini)
        patch(decoded)
        run(*tool, 'b', '-j', '2', '-o', patched, decoded)
        with zipfile.ZipFile(patched, 'a') as z:
            z.write(work/'classes.dex', 'classes3.dex')
        mapping['classes11.dex'] = 'classes3.dex'
        manifest = once(base.read('AndroidManifest.xml'), struct.pack('<HBBI', 8, 0, 16, 176071803),
                        struct.pack('<HBBI', 8, 0, 16, 176071804))
        manifest = once(manifest, '18.6.3-asi0.34'.encode('utf-16le'), '18.6.3-asi0.35'.encode('utf-16le'))
        package_update(args, work, base, patched, manifest, mapping)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ('base', 'out', 'tools', 'apktool', 'keystore', 'android-jar'):
        parser.add_argument('--' + flag, type=Path, required=True)
    parser.add_argument('--ecj', type=Path)
    build(parser.parse_args())
