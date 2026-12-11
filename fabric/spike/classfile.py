"""Minimal class-file reader: methods, fields and the member references each method's code makes, in order."""
import struct, zipfile

OPLEN = {}
for op in range(256): OPLEN[op] = 1
for op in (0x10, 0x12, 0x15, 0x16, 0x17, 0x18, 0x19, 0x36, 0x37, 0x38, 0x39, 0x3a, 0xa9, 0xbc): OPLEN[op] = 2
for op in (0x11, 0x13, 0x14, 0x84, 0x99, 0x9a, 0x9b, 0x9c, 0x9d, 0x9e, 0x9f, 0xa0, 0xa1, 0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7, 0xa8,
           0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xbb, 0xbd, 0xc0, 0xc1, 0xc6, 0xc7): OPLEN[op] = 3
for op in (0xc5,): OPLEN[op] = 4
for op in (0xb9, 0xba, 0xc8, 0xc9): OPLEN[op] = 5
MEMBER_OPS = {0xb2: 'GETSTATIC', 0xb3: 'PUTSTATIC', 0xb4: 'GETFIELD', 0xb5: 'PUTFIELD',
              0xb6: 'INVOKEVIRTUAL', 0xb7: 'INVOKESPECIAL', 0xb8: 'INVOKESTATIC', 0xb9: 'INVOKEINTERFACE'}

def parse(data):
    u2 = lambda o: struct.unpack_from('>H', data, o)[0]
    u4 = lambda o: struct.unpack_from('>I', data, o)[0]
    n = u2(8); cp = [None] * n; o = 10; i = 1
    while i < n:
        t = data[o]
        if t == 1:
            ln = u2(o + 1); cp[i] = ('utf8', data[o + 3:o + 3 + ln].decode('utf-8', 'replace')); o += 3 + ln
        elif t in (3, 4): o += 5
        elif t in (5, 6): o += 9; i += 1
        elif t == 7: cp[i] = ('class', u2(o + 1)); o += 3
        elif t == 8: o += 3
        elif t in (9, 10, 11): cp[i] = ('ref', u2(o + 1), u2(o + 3)); o += 5
        elif t == 12: cp[i] = ('nat', u2(o + 1), u2(o + 3)); o += 5
        elif t == 15: o += 4
        elif t == 16: o += 3
        elif t in (17, 18): o += 5
        elif t in (19, 20): o += 3
        else: raise ValueError('cp tag %d' % t)
        i += 1
    utf = lambda k: cp[k][1]
    def member(k):
        _, c, nt = cp[k]; _, nm, ds = cp[nt]
        return utf(cp[c][1]), utf(nm), utf(ds)
    o += 2                                   # access flags
    this = utf(cp[u2(o)][1]); o += 4         # this, super
    o += 2 + 2 * u2(o)                       # interfaces
    def read_attrs(o):
        out = []
        cnt = u2(o); o += 2
        for _ in range(cnt):
            name = utf(u2(o)); ln = u4(o + 2); out.append((name, o + 6, ln)); o += 6 + ln
        return out, o
    fields = {}
    cnt = u2(o); o += 2
    for _ in range(cnt):
        nm, ds = utf(u2(o + 2)), utf(u2(o + 4)); o += 6
        _, o = read_attrs(o)
        fields[nm] = ds
    methods = {}
    cnt = u2(o); o += 2
    for _ in range(cnt):
        nm, ds = utf(u2(o + 2)), utf(u2(o + 4)); o += 6
        a, o = read_attrs(o)
        refs = []
        for an, ao, al in a:
            if an != 'Code': continue
            clen = u4(ao + 4); c0 = ao + 8; pc = 0
            while pc < clen:
                op = data[c0 + pc]
                if op in MEMBER_OPS:
                    refs.append((MEMBER_OPS[op],) + member(u2(c0 + pc + 1)))
                if op == 0xaa:
                    p = pc + 1 + ((4 - (pc + 1) % 4) % 4); lo = struct.unpack_from('>i', data, c0 + p + 4)[0]; hi = struct.unpack_from('>i', data, c0 + p + 8)[0]
                    pc = p + 12 + 4 * (hi - lo + 1); continue
                if op == 0xab:
                    p = pc + 1 + ((4 - (pc + 1) % 4) % 4); np_ = struct.unpack_from('>i', data, c0 + p + 4)[0]
                    pc = p + 8 + 8 * np_; continue
                if op == 0xc4:
                    pc += 6 if data[c0 + pc + 1] == 0x84 else 4; continue
                pc += OPLEN[op]
        methods[nm + ds] = refs
    return this, fields, methods

def read_jar(path, prefixes=('net/minecraft/', 'com/mojang/')):
    out = {}
    with zipfile.ZipFile(path) as z:
        for e in z.namelist():
            if e.endswith('.class') and e.startswith(prefixes):
                try:
                    this, f, m = parse(z.read(e))
                    out[this] = (f, m)
                except Exception as ex:
                    out[e[:-6]] = ({}, {})
    return out
