#!/usr/bin/env python3
"""Fail the build when a string key is defined twice in one Compose resources folder.

Compose Multiplatform throws IllegalStateException ("has more than one file") at the first lookup of such a key,
so the app crashes at launch in that language (phone shonti.72, 2026-12-18).
"""
import glob, os, re, sys

key = re.compile(r'<(?:string|plurals|string-array)\s+name="([^"]+)"')
bad = 0
for d in sorted(glob.glob("composeApp/src/*/composeResources/values*")):
    seen = {}
    for f in sorted(glob.glob(os.path.join(d, "*.xml"))):
        for k in key.findall(open(f, encoding="utf-8").read()):
            if k in seen:
                print(f"duplicate string '{k}' in {d}: {os.path.basename(seen[k])} and {os.path.basename(f)}")
                bad += 1
            else:
                seen[k] = f
if bad:
    print(f"{bad} duplicate string keys: remove them from one of the files")
    sys.exit(1)
print("no duplicate string keys")
