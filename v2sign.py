#!/usr/bin/env python3
"""Minimal APK Signature Scheme v2 signer (ECDSA P-256 / SHA-256) without page-alignment padding.
usage: v2sign.py key.pem cert.pem in.apk out.apk"""
import hashlib, struct, sys
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

key_pem, crt_pem, src, dst = sys.argv[1:5]
key = serialization.load_pem_private_key(open(key_pem, 'rb').read(), None)
cert = x509.load_pem_x509_certificate(open(crt_pem, 'rb').read())
data = open(src, 'rb').read()

eocd = data.rfind(b'PK\x05\x06')
cd_size, cd_off = struct.unpack('<II', data[eocd + 12:eocd + 20])
entries, cd, eocd_b = data[:cd_off], data[cd_off:cd_off + cd_size], data[eocd:]

def lp(b): return struct.pack('<I', len(b)) + b
def digest(sections):
    chunks = []
    for s in sections:
        for i in range(0, len(s), 1 << 20):
            c = s[i:i + (1 << 20)]
            chunks.append(hashlib.sha256(b'\xa5' + struct.pack('<I', len(c)) + c).digest())
    return hashlib.sha256(b'\x5a' + struct.pack('<I', len(chunks)) + b''.join(chunks)).digest()

ALG = 0x0201  # ECDSA with SHA2-256
dg = digest([entries, cd, eocd_b])
signed = lp(lp(struct.pack('<I', ALG) + lp(dg))) + lp(lp(cert.public_bytes(serialization.Encoding.DER))) + lp(b'')
sig = key.sign(signed, ec.ECDSA(hashes.SHA256()))
pub = key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
signer = lp(signed) + lp(lp(struct.pack('<I', ALG) + lp(sig))) + lp(pub)
value = lp(lp(signer))
pair = struct.pack('<Q', 4 + len(value)) + struct.pack('<I', 0x7109871a) + value
size = len(pair) + 8 + 16
block = struct.pack('<Q', size) + pair + struct.pack('<Q', size) + b'APK Sig Block 42'
new_eocd = eocd_b[:16] + struct.pack('<I', cd_off + len(block)) + eocd_b[20:]
open(dst, 'wb').write(entries + block + cd + new_eocd)
