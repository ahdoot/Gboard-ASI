"""Reduce initial capture batching and reuse the existing editor snapshot on signed 0.37."""
import argparse
import hashlib
from pathlib import Path
import struct
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))
from update_apk import compile_bridge, package_update, run

BASE = '39daff790976805e4af712f59144d67fad693aea2d2592383fc5658ea9234c86'
PREFIX = 'Llocal/gboard/asi/'
READS = PREFIX + 'InitialAudioReads;'
PHRASE = PREFIX + 'DictatedText;'
EXTRACT = 'Landroid/view/inputmethod/ExtractedText;'


def once(data, old, new):
    if data.count(old) != 1:
        raise ValueError(f'Expected one match for {old!r}')
    return data.replace(old, new)


def patch_audio(data):
    # 64 startup blocks replace 16 ordinary blocks. Reserve the extra 48 slots
    # so even a slow cold model load can buffer the same duration of captured speech.
    data = once(data, '    const/16 v1, 0x181', '    const/16 v1, 0x1b1')
    data = once(data, '    move v10, v9\n\n    move v11, v10',
                f'    new-instance v10, {READS}\n\n'
                f'    invoke-direct {{v10}}, {READS}-><init>()V\n\n    move v11, v8')
    target = '    invoke-virtual {v3, v6, v8, v0, v8}, Landroid/media/AudioRecord;->read([SIII)I'
    data = once(data, target, f'    invoke-virtual {{v10}}, {READS}->nextSize()I\n'
                '    move-result v0\n\n' + target)
    return once(data, '    add-int/2addr v10, v0\n\n    .line 138\n'
                '    rem-int/lit8 v5, v10, 0x8\n\n    if-nez v5, :cond_10',
                f'    invoke-virtual {{v10, v12}}, {READS}->recorded(I)Z\n'
                '    move-result v5\n\n    if-eqz v5, :cond_10')


def patch_host(folder):
    files = folder / 'smali/local/gboard/asi'
    audio = files / 'LocalSpeech.smali'
    audio.write_text(patch_audio(audio.read_text()))
    phrase = files / 'DictatedText.smali'
    seed = f"""
.method seedContext({EXTRACT})V
    .locals 1
    invoke-static {{p1}}, {PREFIX}InitialCursor;->preceding({EXTRACT})Ljava/lang/Integer;
    move-result-object v0
    iput-object v0, p0, {PHRASE}->preceding:Ljava/lang/Integer;
    return-void
.end method
"""
    phrase.write_text(phrase.read_text() + seed)
    voice = files / 'AsiVoice.smali'
    ctor = f'    invoke-direct {{v1, v4, v2, v3}}, {PHRASE}-><init>(Landroid/view/inputmethod/InputConnection;II)V'
    voice.write_text(once(voice.read_text(), ctor, ctor + '\n\n'
                          f'    invoke-virtual {{v1, v6}}, {PHRASE}->seedContext({EXTRACT})V'))


def build(args):
    with args.base.open('rb') as source:
        if hashlib.file_digest(source, 'sha256').hexdigest() != BASE:
            raise ValueError('Expected the signed Gboard ASI 0.37 APK')
    if args.out.exists():
        raise ValueError('Choose a fresh output path')
    with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(args.base) as base:
        work = Path(temp)
        compile_bridge(args, work, HERE/'InitialAudioReads.java', HERE/'InitialCursor.java')
        mini, decoded, patched = work/'host.zip', work/'decoded', work/'patched.zip'
        with zipfile.ZipFile(mini, 'w') as archive:
            archive.writestr('classes.dex', base.read('classes6.dex'))
        tool = ['java', '-Xmx1200m', '-jar', args.apktool]
        run(*tool, 'd', '-r', '-j', '2', '-o', decoded, mini)
        patch_host(decoded)
        run(*tool, 'b', '-j', '2', '-o', patched, decoded)
        manifest = once(base.read('AndroidManifest.xml'), struct.pack('<HBBI', 8, 0, 16, 176071806),
                        struct.pack('<HBBI', 8, 0, 16, 176071807))
        manifest = once(manifest, '18.6.3-asi0.37'.encode('utf-16le'), '18.6.3-asi0.38'.encode('utf-16le'))
        if 'classes16.dex' in base.namelist():
            raise ValueError('Unexpected existing bridge')
        package_update(args, work, base, patched, manifest, {'classes6.dex': 'classes.dex'}, 'classes16.dex')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('base', 'out', 'tools', 'apktool', 'android-jar', 'keystore'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--ecj', type=Path)
    build(parser.parse_args())
