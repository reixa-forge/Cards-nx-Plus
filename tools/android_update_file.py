#!/usr/bin/env python3
"""CardsNX "Check for updates": the version file published beside the APK.

    python3 tools/android_update_file.py write <apk> <badging.txt> <versionCode> <versionName> <out.json>
    python3 tools/android_update_file.py check <apk> <badging.txt> <version.json> <versionCode>
    python3 tools/android_update_file.py --self-test

<badging.txt> is `aapt2 dump badging <apk>`; its first line names the APK's versionCode and
versionName. `write` checks that they are the ones CI stamped and writes
    {"versionCode":N,"versionName":"1.N","sha256":"<hex of the APK>"}
`check` (on the files as published) checks the version file against the APK: same versionCode
(the one this run built), same versionName, and the APK's SHA-256.
"""
import hashlib
import json
import re
import sys

BADGING_RE = re.compile(r"versionCode='(\d+)' versionName='([^']*)'")


def badging(path):
    with open(path, encoding="utf-8", errors="replace") as f:
        first = f.readline()
    m = BADGING_RE.search(first)
    if not m:
        raise SystemExit(f"no versionCode/versionName in {path}: {first.strip()!r}")
    return int(m.group(1)), m.group(2)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def write(apk, badging_txt, code, name, out):
    got = badging(badging_txt)
    if got != (int(code), name):
        raise SystemExit(f"APK is {got}, CI stamped {(int(code), name)}")
    data = {"versionCode": int(code), "versionName": name, "sha256": sha256(apk)}
    with open(out, "w", encoding="utf-8") as f:
        json.dump(data, f, separators=(",", ":"))
    return 0


def check(apk, badging_txt, version_json, code):
    with open(version_json, encoding="utf-8") as f:
        v = json.load(f)
    code_apk, name_apk = badging(badging_txt)
    problems = []
    if v.get("versionCode") != code_apk:
        problems.append(f"version file versionCode {v.get('versionCode')} != APK {code_apk}")
    if code_apk != int(code):
        problems.append(f"published APK is {code_apk}, this run built {code}")
    if v.get("versionName") != name_apk:
        problems.append(f"version file versionName {v.get('versionName')!r} != APK {name_apk!r}")
    if v.get("sha256") != sha256(apk):
        problems.append("version file sha256 is not the published APK's")
    for p in problems:
        print("android_update_file:", p, file=sys.stderr)
    if problems:
        return 1
    print(f"published update OK: versionCode {code_apk}, versionName {name_apk}, sha256 {v['sha256']}")
    return 0


def self_test():
    import os
    import tempfile
    with tempfile.TemporaryDirectory() as d:
        apk = os.path.join(d, "a.apk")
        with open(apk, "wb") as f:
            f.write(b"PK\x03\x04 not really an apk")
        b = os.path.join(d, "badging.txt")
        with open(b, "w") as f:
            f.write("package: name='dev.reixaforge.cardsnx' versionCode='1042' versionName='1.42' platformBuildVersionName='15'\n")
        out = os.path.join(d, "v.json")
        assert write(apk, b, "1042", "1.42", out) == 0
        with open(out) as f:
            text = f.read()
        assert text == '{"versionCode":1042,"versionName":"1.42","sha256":"%s"}' % sha256(apk), text
        assert check(apk, b, out, "1042") == 0
        assert check(apk, b, out, "1043") == 1
        try:
            write(apk, b, "1043", "1.43", out)
            raise AssertionError("write accepted a wrong versionCode")
        except SystemExit:
            pass
        with open(apk, "ab") as f:
            f.write(b"changed")
        assert check(apk, b, out, "1042") == 1
    print("android_update_file self-test: OK")
    return 0


def main(argv):
    if argv == ["--self-test"]:
        return self_test()
    if len(argv) == 6 and argv[0] == "write":
        return write(*argv[1:])
    if len(argv) == 5 and argv[0] == "check":
        return check(*argv[1:])
    print(__doc__.strip(), file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
