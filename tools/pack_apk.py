#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 classes.dex 塞进 aapt2 产出的 APK（纯标准库，替代 zip 命令）。"""

import shutil
import sys
import zipfile


def main():
    if len(sys.argv) != 4:
        print("usage: pack_apk.py base.apk classes.dex out.apk")
        return 2
    base, dex, out = sys.argv[1], sys.argv[2], sys.argv[3]
    shutil.copyfile(base, out)
    with zipfile.ZipFile(out, "a", zipfile.ZIP_DEFLATED) as z:
        z.write(dex, "classes.dex")
    with zipfile.ZipFile(out) as z:
        names = z.namelist()
    print("packed:", out, "entries:", len(names))
    if "classes.dex" not in names or "AndroidManifest.xml" not in names:
        print("ERROR: missing required entries")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
