"""Append the private microphone service to the pinned binary manifest, preserving resource IDs."""
import struct

U = 0xffffffff


def add_service(data):
    return _extend_manifest(data, ['android.permission.FOREGROUND_SERVICE_MICROPHONE',
                                   'android.permission.SYSTEM_ALERT_WINDOW'], add_microphone=True)


def add_recents_permission(data):
    return _extend_manifest(data, ['android.permission.REORDER_TASKS'], add_microphone=False)


def _extend_manifest(data, permissions, add_microphone):
    pack = struct.pack
    pool_size, count, styles, flags, start, style_start = struct.unpack_from('<6I', data, 12)
    assert (styles, flags, style_start) == (0, 0, 0)
    offsets = list(struct.unpack_from(f'<{count}I', data, 36))
    blob = bytearray(data[8 + start:8 + pool_size])
    names = []
    for offset in offsets:
        size, = struct.unpack_from('<H', blob, offset)
        names.append(blob[offset + 2:offset + 2 + size*2].decode('utf-16le'))

    def string(name):
        if name not in names:
            offsets.append(len(blob))
            blob.extend(pack('<H', len(name)) + name.encode('utf-16le') + b'\0\0')
            names.append(name)
        return names.index(name)

    ns = string('http://schemas.android.com/apk/res/android')
    at = 8 + pool_size
    kind, header, size = struct.unpack_from('<HHI', data, at)
    assert kind == 0x180
    ids = list(struct.unpack_from(f'<{(size-header)//4}I', data, at+header))
    def attr(resid, typ, value):
        return pack('<IIIHBBI', ns, ids.index(resid), value if typ == 3 else U, 8, 0, typ, value)

    def node(tag, attributes):
        idx = string(tag)
        n = len(attributes)
        return (pack('<HHIIIII6H', 0x102, 16, 36 + 20*n, 0, U, U, idx, 20, 20, n, 0, 0, 0)
                + b''.join(attributes) + pack('<HHIIIII', 0x103, 16, 24, 0, U, U, idx))

    uses = b''.join(node('uses-permission', [attr(0x1010003, 3, string(p))]) for p in permissions)
    svc = b''
    if add_microphone:
        service = string('local.gboard.asi.DictationMicService')
        svc = node('service', [attr(0x1010003, 3, service), attr(0x1010010, 0x12, 0),
                               attr(0x1010599, 0x11, 0x80)])
    body = bytearray()
    hits = []
    while at < len(data):
        kind, header, size = struct.unpack_from('<HHI', data, at)
        if kind in (0x102, 0x103):
            idx, = struct.unpack_from('<I', data, at+20)
            if names[idx] == 'application':
                body.extend(uses if kind == 0x102 else svc)
                hits.append(kind)
        body.extend(data[at:at+size])
        at += size
    assert hits == [0x102, 0x103]
    count = len(names)
    blob.extend(b'\0' * (-len(blob) % 4))
    start = 28 + 4*count
    pool = (pack('<HHI5I', 1, 28, start+len(blob), count, 0, 0, start, 0)
            + pack(f'<{count}I', *offsets) + blob)
    return pack('<HHI', 3, 8, 8 + len(pool) + len(body)) + pool + body
