"""Build the live-preview update for the signed ASI 0.38 keyboard."""
import argparse
import hashlib
from pathlib import Path
import struct
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[2]))
from update_apk import compile_bridge, package_update, run

BASE = '9ad9fd313b1441c295ab17b9e3bb3724b87218152d016016e90c098d23d69b5f'
PREFIX = 'Llocal/gboard/asi/'
HOST = PREFIX + 'LocalSpeech;'
QUEUE = PREFIX + 'LivePreviews;'
FIELD = HOST + '->previews:' + QUEUE
RUN = 'Ljava/lang/Runnable;'


def once(data, old, new):
    if data.count(old) != 1:
        raise ValueError(f'Expected one match for {old!r}')
    return data.replace(old, new)


def instrument(data):
    if data.count(PREFIX + 'InitialAudioReads;') != 4:
        raise ValueError('Unexpected 0.38 recorder')
    data = data.replace(PREFIX + 'InitialAudioReads;', PREFIX + 'StreamingReads;')
    # Extra queue entries cover the extra short read in each steady 320 ms
    # period, preserving the existing 15+ seconds of cold-start buffering.
    data = once(data, '    const/16 v1, 0x1b1', '    const/16 v1, 0x1e1')
    anchor = '.field private static final decoder:'
    data = once(data, anchor, f'.field private final previews:{QUEUE}\n\n' + anchor)
    anchor = '    iput-object v0, p0, ' + HOST + '->micLock:Ljava/lang/Object;'
    data = once(data, anchor, anchor + f'\n\n    new-instance v0, {QUEUE}\n'
                f'    invoke-direct {{v0}}, {QUEUE}-><init>()V\n'
                f'    iput-object v0, p0, {FIELD}')
    # v7 is the final flag; v4 holds the transcript and must survive this call.
    # Using a helper avoids borrowing any live registers in the decoder loop.
    anchor = f'    invoke-direct {{p0, v8}}, {HOST}->emit({RUN})V'
    data = once(data, anchor, f'    invoke-direct {{p0, v8, v7}}, {HOST}->emitWords({RUN}Z)V')
    anchor = '    invoke-virtual {v4, v3}, Lcom/k2fsa/sherpa/onnx/OnlineRecognizer;->reset(Lcom/k2fsa/sherpa/onnx/OnlineStream;)V'
    data = once(data, anchor, anchor + f'\n\n    iget-object v4, p0, {FIELD}\n'
                f'    invoke-virtual {{v4}}, {QUEUE}->newPhrase()V')
    return data + f"""
.method private emitWords({RUN}Z)V
    .locals 1
    iget-object v0, p0, {FIELD}
    invoke-virtual {{v0, p1, p2}}, {QUEUE}->delivery({RUN}Z){RUN}
    move-result-object v0
    invoke-direct {{p0, v0}}, {HOST}->emit({RUN})V
    return-void
.end method
"""


def build(args):
    with args.base.open('rb') as source:
        if hashlib.file_digest(source, 'sha256').hexdigest() != BASE:
            raise ValueError('Expected signed Gboard ASI 0.38')
    if args.out.exists():
        raise ValueError('Choose a fresh output path')
    with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(args.base) as base:
        work = Path(temp)
        compile_bridge(args, work, HERE/'LivePreviews.java', HERE/'StreamingReads.java')
        mini, decoded, patched = work/'host.zip', work/'decoded', work/'patched.zip'
        with zipfile.ZipFile(mini, 'w') as z:
            z.writestr('classes.dex', base.read('classes6.dex'))
        tool = ['java', '-Xmx1200m', '-jar', args.apktool]
        run(*tool, 'd', '-r', '-j', '2', '-o', decoded, mini)
        local = decoded/'smali/local/gboard/asi/LocalSpeech.smali'
        local.write_text(instrument(local.read_text()))
        run(*tool, 'b', '-j', '2', '-o', patched, decoded)
        manifest = once(base.read('AndroidManifest.xml'), struct.pack('<HBBI', 8, 0, 16, 176071807),
                        struct.pack('<HBBI', 8, 0, 16, 176071808))
        manifest = once(manifest, '18.6.3-asi0.38'.encode('utf-16le'), '18.6.3-asi0.39'.encode('utf-16le'))
        if 'classes17.dex' in base.namelist():
            raise ValueError('Unexpected existing bridge')
        package_update(args, work, base, patched, manifest, {'classes6.dex': 'classes.dex'}, 'classes17.dex')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('base', 'out', 'tools', 'apktool', 'android-jar', 'keystore'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--ecj', type=Path)
    build(parser.parse_args())
