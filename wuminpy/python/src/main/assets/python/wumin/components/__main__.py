"""支持 python3 -m wumin.components list|install|remove。"""
import sys

from . import main

if __name__ == "__main__":
    sys.exit(main(sys.argv))
