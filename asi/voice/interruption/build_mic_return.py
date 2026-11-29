"""Build the task-switching update on the signed ASI 0.27 APK."""
import argparse
import hashlib
import os
from pathlib import Path
import struct
import tempfile
import zipfile

from manifest import add_recents_permission
from build import compile_java, once, package_update

BASE_SHA256 = 'ce6cb0ebaaadcae87efc6671be3dbd7ca6df0cda103c6b94008f55f5941c74b1'


def build(args):
    with args.base.open('rb') as stream:
        if hashlib.file_digest(stream, 'sha256').hexdigest() != BASE_SHA256:
            raise ValueError('Expected the original signed Gboard-ASI-0.27.apk')
    if args.out.exists() or not os.environ.get('ASI_KS_PASS'):
        raise ValueError('Choose a new output path and supply the existing signing credentials')
    with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(args.base) as base:
        work = Path(temp)
        compile_java(args, work)
        patch = work / 'interruption.zip'
        with zipfile.ZipFile(patch, 'w') as archive:
            archive.write(work / 'classes.dex', 'classes11.dex')
        manifest = once(base.read('AndroidManifest.xml'), struct.pack('<HBBI', 8, 0, 16, 176071796),
                        struct.pack('<HBBI', 8, 0, 16, 176071797))
        manifest = once(manifest, '18.6.3-asi0.27'.encode('utf-16le'), '18.6.3-asi0.28'.encode('utf-16le'))
        package_update(args, work, base, patch, add_recents_permission(manifest), {'classes11.dex': 'classes11.dex'})


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ('base', 'out', 'android-jar', 'tools', 'keystore'):
        parser.add_argument('--' + key, type=Path, required=True)
    parser.add_argument('--ecj', type=Path)
    build(parser.parse_args())
