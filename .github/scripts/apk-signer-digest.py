#!/usr/bin/env python3
"""Prints the SHA-256 of the signing certificate(s) in an APK's v2/v3 signature block, one per line, sorted.
Used by shonti-english-apk.sh to check that the English APK has the same signer as the regular one
(apksigner's --print-certs text changes between build-tools versions)."""
import hashlib, struct, sys

def lp(buf, off):
    n, = struct.unpack_from('<I', buf, off)
    return buf[off + 4:off + 4 + n], off + 4 + n

data = open(sys.argv[1], 'rb').read()
eocd = data.rfind(b'PK\x05\x06')
cd_off, = struct.unpack_from('<I', data, eocd + 16)
if data[cd_off - 16:cd_off] != b'APK Sig Block 42':
    sys.exit('no APK signing block')
size, = struct.unpack_from('<Q', data, cd_off - 24)
pos, end = cd_off - size - 8 + 8, cd_off - 24
digests = set()
while pos < end:
    n, = struct.unpack_from('<Q', data, pos)
    pid, = struct.unpack_from('<I', data, pos + 8)
    value = data[pos + 12:pos + 8 + n]
    if pid in (0x7109871A, 0xF05368C0, 0x1B93AD61):  # v2, v3, v3.1
        signers, _ = lp(value, 0)
        o = 0
        while o < len(signers):
            signer, o = lp(signers, o)
            signed, _ = lp(signer, 0)
            _, after_digests = lp(signed, 0)
            certs, _ = lp(signed, after_digests)
            cert, _ = lp(certs, 0)
            digests.add(hashlib.sha256(cert).hexdigest())
    pos += 8 + n
if not digests:
    sys.exit('no v2/v3 signer found')
print('\n'.join(sorted(digests)))
