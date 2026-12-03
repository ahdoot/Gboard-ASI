"""Build the voice spelling update from signed 0.35 and a private vocabulary JSON."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))
from update_apk import compile_bridge, package_update, run

BASE = 'e211253d1fe10aeb79170b9d7dee01ebb61879ecded5a0cb894c55360db92134'


def once(text, before, after):
    if text.count(before) != 1:
        raise ValueError('Missing or ambiguous patch in signed 0.35')
    return text.replace(before, after, 1)


def make_terms(data):
    rows, hints = data['replace'], data['hint']
    seen = {'palates', 'palettes', 'pallets'}
    for row in [*rows, *([h] for h in hints)]:
        if not isinstance(row, list) or not row:
            raise ValueError('Expected a canonical name followed by optional spoken forms')
        for term in row:
            if not isinstance(term, str) or not 1 <= len(term) <= 96 or term != term.strip() or not term.isprintable():
                raise ValueError('Invalid voice spelling')
            key = re.sub(r'[\s\-‐‑]+', ' ', term.casefold())
            if key in seen:
                raise ValueError('Duplicate voice spelling')
            seen.add(key)

    def array(items):
        return '{' + ', '.join(json.dumps(s, ensure_ascii=False) for s in items) + '}'

    return ('package local.gboard.asi;\nfinal class VoiceTerms {\n'
            'static final String[][] REPLACE = {\n' + ',\n'.join(array(r) for r in rows) + '\n};\n'
            'static final String[] HINT = ' + array(hints) + ';\n}\n')


def patch(folder):
    root = folder / 'smali/local/gboard/asi'
    p = root / 'AsiVoice.smali'
    s = p.read_text()
    # Both speech engines feed this method, including the interruption journal.
    start = s.index('.method private write(ILjava/lang/String;Z)V')
    end = s.index('.end method', start)
    point = '    :cond_0\n'
    hook = ('    invoke-static {p2}, Llocal/gboard/asi/VoiceSpellings;->format(Ljava/lang/String;)Ljava/lang/String;'
            '\n    move-result-object p2\n')
    p.write_text(s[:start] + once(s[start:end], point, point + hook) + s[end:])

    p = root / 'AsiVoice$DeviceSpeech.smali'
    point = '    invoke-virtual {v1, v0}, Landroid/speech/SpeechRecognizer;->startListening(Landroid/content/Intent;)V'
    p.write_text(once(p.read_text(), point,
                      '    invoke-static {v0}, Llocal/gboard/asi/VoiceHints;->apply(Landroid/content/Intent;)V\n' + point))


def build(a):
    with a.base.open('rb') as stream:
        if hashlib.file_digest(stream, 'sha256').hexdigest() != BASE:
            raise ValueError('Expected the signed Gboard-ASI-0.35.apk')
    if a.out.exists():
        raise ValueError('Choose a fresh output path')
    with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(a.base) as base:
        if 'classes15.dex' in base.namelist():
            raise ValueError('Voice vocabulary DEX slot is occupied')
        work = Path(temp)
        source = work / 'VoiceTerms.java'
        source.write_text(make_terms(json.loads(a.vocabulary.read_text(encoding='utf-8'))), encoding='utf-8')
        compile_bridge(a, work, HERE / 'VoiceSpellings.java', HERE / 'VoiceHints.java', source)
        tool = ['java', '-Xmx1000m', '-jar', a.apktool]
        mini, decoded, patched = work/'voice.zip', work/'decoded', work/'patched.zip'
        with zipfile.ZipFile(mini, 'w') as z:
            z.writestr('classes.dex', base.read('classes6.dex'))
        run(*tool, 'd', '-r', '-j', '2', '-o', decoded, mini)
        patch(decoded)
        run(*tool, 'b', '-j', '2', '-o', patched, decoded)
        manifest = once(base.read('AndroidManifest.xml'), struct.pack('<HBBI', 8, 0, 16, 176071804),
                        struct.pack('<HBBI', 8, 0, 16, 176071805))
        manifest = once(manifest, '18.6.3-asi0.35'.encode('utf-16le'), '18.6.3-asi0.36'.encode('utf-16le'))
        package_update(a, work, base, patched, manifest, {'classes6.dex': 'classes.dex'}, 'classes15.dex')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('base', 'out', 'tools', 'apktool', 'android-jar', 'keystore', 'vocabulary'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--ecj', type=Path)
    build(parser.parse_args())
