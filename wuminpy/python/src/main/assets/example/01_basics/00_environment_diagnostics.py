"""Environment diagnostics helper."""

import os
import sys


print("cwd:", os.getcwd(), flush=True)
print("prefix:", sys.prefix, flush=True)
print("executable:", sys.executable or "<embedded>", flush=True)
print("path entries:", flush=True)
for item in sys.path:
    print(" -", item, flush=True)
print("FIX_ENV_DIAGNOSTICS_OK", flush=True)
