"""Hash, HMAC, base64 and zlib examples with no network or permissions."""

import base64
import hashlib
import hmac
import zlib


def main():
    message = b"WuminPy"
    secret = b"demo-secret"

    digest = hashlib.sha256(message).hexdigest()
    signature = hmac.new(secret, message, hashlib.sha256).hexdigest()
    encoded = base64.b64encode(message).decode("ascii")
    compressed = zlib.compress(message)

    print("sha256:", digest, flush=True)
    print("hmac:", signature[:16], flush=True)
    print("base64:", encoded, flush=True)
    print("zlib_roundtrip:", zlib.decompress(compressed) == message, flush=True)
    print("CRYPTO_CODEC_OK", flush=True)


main()
