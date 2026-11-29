"""Build the floating-mic return update on the signed ASI 0.26 APK."""
import argparse
import hashlib
import os
from pathlib import Path
import struct
import tempfile
import zipfile

from build import compile_java, once, package_update

BASE_SHA256 = 'b8621d20cdf4c62d85bb4b8e3ba44835a5487bdb23c0bcd318d500f5c3036bfb'


def build(args):
    with args.base.open('rb') as stream:
        if hashlib.file_digest(stream, 'sha256').hexdigest() != BASE_SHA256:
            raise ValueError('Expected the original signed Gboard-ASI-0.26.apk')
    if args.out.exists() or not os.environ.get('ASI_KS_PASS'):
        raise ValueError('Choose a new output path and supply the existing signing credentials')
    with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(args.base) as base:
        work = Path(temp)
        compile_java(args, work)
        patch = work / 'interruption.zip'
        with zipfile.ZipFile(patch, 'w') as archive:
            archive.write(work / 'classes.dex', 'classes11.dex')
        manifest = once(base.read('AndroidManifest.xml'), struct.pack('<HBBI', 8, 0, 16, 176071795),
                        struct.pack('<HBBI', 8, 0, 16, 176071796))
        manifest = once(manifest, '18.6.3-asi0.26'.encode('utf-16le'), '18.6.3-asi0.27'.encode('utf-16le'))
        package_update(args, work, base, patch, manifest, {'classes11.dex': 'classes11.dex'})


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ('base', 'out', 'android-jar', 'tools', 'keystore'):
        parser.add_argument('--' + key, type=Path, required=True)
    parser.add_argument('--ecj', type=Path)
    build(parser.parse_args())
