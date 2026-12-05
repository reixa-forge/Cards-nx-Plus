#!/usr/bin/env python3
"""CardsNX Android companion: guard rails the CI checks on every build.

    python3 tools/check_android_app.py <android dir> <deps.txt>
    python3 tools/check_android_app.py --self-test

<deps.txt> is the output of
    gradle :app:dependencies --configuration releaseRuntimeClasspath

Exit 1 if
  * the release runtime classpath holds a dependency whose group is not on the allowlist
    (ALLOWED_GROUPS below: an unknown group fails until someone adds it on purpose), or one that
    looks like Google Play services, Firebase, ML Kit or an analytics/crash/ads SDK;
  * any text file under app/src/main has an http(s):// or ws(s):// literal
    other than the two Switch URL templates, whose host must be a Kotlin
    template variable ($ip or ${...}):
        ws://$ip:8765/ws?key=...   http://$ip:8765/icon/<TID16>?key=...
    and the update check's base, exactly this string and nothing appended
    (the app resolves the two file names against it; asked only on the
    user's tap in Settings):
        https://github.com/reixa-forge/homenx/releases/download/latest/
    and the Online tab's Nextendo base, exactly this string (paths are appended in code;
    asked only while that tab is open):
        https://nextendo.network
    (only res/raw/lexend_license.txt and res/raw/space_grotesk_license.txt, the fonts' OFL texts,
    are exempt);
  * app/src/main mentions WebView.
"""
import os
import re
import sys

# The groups the release runtime classpath may hold: a group is allowed when it equals an entry or
# lies below it (entry + "."). Anything else, however harmless it looks, fails the build.
# (Test-only libraries, org.robolectric and junit, are not on the release classpath and so not here.)
ALLOWED_GROUPS = (
    "androidx",             # Compose, lifecycle, navigation, datastore, camera, core ...
    "org.jetbrains",        # Kotlin stdlib, kotlinx coroutines/serialization, annotations
    "com.squareup",         # okhttp3, okio
    "io.coil-kt",           # coil3
    "com.google.zxing",     # QR decoding
    "com.google.guava",     # listenablefuture (CameraX)
    "com.google.auto.value",   # annotations only (from CameraX/Guava)
    "com.google.accompanist",  # drawablepainter, pulled in by coil-compose
)
FORBIDDEN_PREFIXES = ("com.google.android.gms", "com.google.firebase", "com.google.mlkit")
# Words that mark analytics, crash reporting or ads SDKs, matched against the
# group and artifact split on . - _ :
FORBIDDEN_WORDS = {
    "analytics", "crashlytics", "crash", "crashreporting", "ads", "admob", "adservices",
    "sentry", "bugsnag", "appcenter", "appsflyer", "adjust", "mixpanel", "amplitude",
    "flurry", "segment", "datadog", "newrelic", "instabug", "acra", "facebook", "applovin",
    "unity3d", "ironsource", "mopub", "branch",
}
# "group:artifact:version" as Gradle prints it after the tree drawing.
DEP_RE = re.compile(r"^[\s|+\\-]*([A-Za-z0-9_.\-]+):([A-Za-z0-9_.\-]+)(?::\S+)?")

URL_RE = re.compile(r"\b(?:https?|wss?)://[^\s\"'<>`)]*")
# Host = a Kotlin string-template variable only: $ip or ${...}.
_HOST = r"\$(?:[A-Za-z_][A-Za-z0-9_]*|\{[^{}/\s]+\})"
ALLOWED_URLS = (
    re.compile(r"^ws://" + _HOST + r":8765/ws\?key="),
    re.compile(r"^http://" + _HOST + r":8765/icon/"),
)
# "Check for updates" (Settings): the fork's release "latest", exactly. Anything longer, shorter
# or on another host (a look-alike, userinfo, the redirect's objects.githubusercontent.com) fails.
UPDATE_BASE = "https://github.com/reixa-forge/homenx/releases/download/latest/"
# The Online tab (Nextendo's live counts and game pictures): the site's origin, exactly.
NEXTENDO_BASE = "https://nextendo.network"
# XML namespace declarations (xmlns:android="http://schemas.android.com/...") are not network URLs.
XMLNS_RE = re.compile(r"xmlns(?::\w+)?\s*=\s*\"[^\"]*\"")
# The bundled fonts' OFL licence texts name the OFL's own web pages.
EXEMPT = {os.path.join("res", "raw", "lexend_license.txt"), os.path.join("res", "raw", "space_grotesk_license.txt")}


def is_binary(path):
    with open(path, "rb") as f:
        return b"\0" in f.read(8192)


def check_deps(path, report=True):
    errors = []
    seen = set()
    groups = set()
    with open(path, encoding="utf-8", errors="replace") as f:
        for line in f:
            if not line[:1] in "+|\\ " or "---" not in line:
                continue
            m = DEP_RE.match(line)
            if not m:
                continue
            group, artifact = m.group(1), m.group(2)
            if (group, artifact) in seen:
                continue
            seen.add((group, artifact))
            words = set(re.split(r"[.\-_]", group.lower())) | set(re.split(r"[.\-_]", artifact.lower()))
            if group.startswith(FORBIDDEN_PREFIXES) or words & FORBIDDEN_WORDS:
                errors.append(f"forbidden dependency: {group}:{artifact}")
            elif not allowed_group(group):
                errors.append(f"dependency group not on the allowlist: {group}:{artifact}")
            groups.add(group)
    if not seen:
        errors.append(f"no dependencies found in {path} (wrong file or configuration?)")
    elif report:
        print(f"check_android_app: {len(seen)} dependencies in groups: {', '.join(sorted(groups))}")
    return errors


def allowed_group(group):
    return any(group == g or group.startswith(g + ".") for g in ALLOWED_GROUPS)


def check_sources(android_dir):
    errors = []
    root = os.path.join(android_dir, "app", "src", "main")
    if not os.path.isdir(root):
        return [f"missing {root}"]
    for dirpath, _, files in os.walk(root):
        for name in files:
            p = os.path.join(dirpath, name)
            if os.path.relpath(p, root) in EXEMPT or is_binary(p):
                continue
            rel = os.path.relpath(p, android_dir)
            with open(p, encoding="utf-8", errors="replace") as f:
                for n, line in enumerate(f, 1):
                    if "WebView" in line:
                        errors.append(f"{rel}:{n}: WebView is not allowed")
                    for url in URL_RE.findall(XMLNS_RE.sub("", line)):
                        if url not in (UPDATE_BASE, NEXTENDO_BASE) and not any(a.match(url) for a in ALLOWED_URLS):
                            errors.append(f"{rel}:{n}: URL not allowed: {url}")
    return errors


def self_test():
    import tempfile
    failures = []

    def run(files, deps):
        with tempfile.TemporaryDirectory() as d:
            for rel, text in files.items():
                p = os.path.join(d, "app", "src", "main", rel)
                os.makedirs(os.path.dirname(p), exist_ok=True)
                with open(p, "w", encoding="utf-8") as f:
                    f.write(text)
            dp = os.path.join(d, "deps.txt")
            with open(dp, "w", encoding="utf-8") as f:
                f.write(deps)
            return check_deps(dp, report=False) + check_sources(d)

    good_deps = (
        "+--- androidx.core:core-ktx:1.15.0\n"
        "+--- org.jetbrains.kotlin:kotlin-stdlib:2.0.21\n"
        "+--- org.jetbrains:annotations:23.0.0\n"
        "+--- io.coil-kt.coil3:coil-compose:3.0.4\n"
        "+--- com.google.zxing:core:3.5.3\n"
        "+--- com.google.guava:listenablefuture:1.0\n"
        "\\--- com.squareup.okhttp3:okhttp:4.12.0\n"
    )
    kt = os.path.join("java", "x", "A.kt")
    good = {
        kt: 'val a = "ws://$ip:8765/ws?key=$key"\n'
            'val b = "http://${host.ip}:8765/icon/$tid?key=$key"\n'
            'val c = "ws://${ip}:8765/ws?key=${k}"\n'
            'val d = "https://github.com/reixa-forge/homenx/releases/download/latest/".toHttpUrl()\n'
            'val e = "https://nextendo.network"\n',
        "AndroidManifest.xml": '<manifest xmlns:android="http://schemas.android.com/apk/res/android" />\n',
        os.path.join("res", "raw", "lexend_license.txt"): "https://openfontlicense.org\n",
        os.path.join("res", "raw", "space_grotesk_license.txt"): "https://openfontlicense.org\n",
    }
    if run(good, good_deps):
        failures.append(f"good tree rejected: {run(good, good_deps)}")
    bad_cases = {
        "foreign ws host": ({kt: 'val a = "ws://evil.com:8765/ws?key=x"\n'}, good_deps),
        "literal ws ip": ({kt: 'val a = "ws://192.168.1.9:8765/ws?key=$k"\n'}, good_deps),
        "foreign http": ({kt: 'val a = "http://1.2.3.4/x"\n'}, good_deps),
        "https": ({kt: 'val a = "https://example.com"\n'}, good_deps),
        "url in asset": ({os.path.join("assets", "a.js"): 'fetch("https://x.io")\n'}, good_deps),
        "url in raw txt": ({os.path.join("res", "raw", "n.txt"): "see http://x.io\n"}, good_deps),
        "WebView": ({kt: "import android.webkit.WebView\n"}, good_deps),
        # The update check's one GitHub base, and nothing near it.
        "github other repo": ({kt: 'val u = "https://github.com/someone/homenx/releases/download/latest/"\n'}, good_deps),
        "github other tag": ({kt: 'val u = "https://github.com/reixa-forge/homenx/releases/download/v1/"\n'}, good_deps),
        "github longer path": ({kt: 'val u = "https://github.com/reixa-forge/homenx/releases/download/latest/x.apk"\n'}, good_deps),
        "github base + template": ({kt: 'val u = "https://github.com/reixa-forge/homenx/releases/download/latest/$name"\n'}, good_deps),
        "github over http": ({kt: 'val u = "http://github.com/reixa-forge/homenx/releases/download/latest/"\n'}, good_deps),
        "github lookalike host": ({kt: 'val u = "https://github.com.evil.io/reixa-forge/homenx/releases/download/latest/"\n'}, good_deps),
        "github userinfo": ({kt: 'val u = "https://github.com@evil.io/reixa-forge/homenx/releases/download/latest/"\n'}, good_deps),
        "github api": ({kt: 'val u = "https://api.github.com/repos/reixa-forge/homenx/releases/latest"\n'}, good_deps),
        "github objects": ({kt: 'val u = "https://objects.githubusercontent.com/github-production-release-asset/1"\n'}, good_deps),
        "nextendo path": ({kt: 'val u = "https://nextendo.network/api/online-counts"\n'}, good_deps),
        "nextendo http": ({kt: 'val u = "http://nextendo.network"\n'}, good_deps),
        "nextendo lookalike": ({kt: 'val u = "https://nextendo.network.evil.io"\n'}, good_deps),
        "nextendo template": ({kt: 'val u = "https://nextendo.network$path"\n'}, good_deps),
        "github without path": ({kt: 'val u = "https://github.com/"\n'}, good_deps),
        "firebase": ({}, good_deps + "+--- com.google.firebase:firebase-messaging:24.0.0\n"),
        "gms": ({}, good_deps + "|    \\--- com.google.android.gms:play-services-base:18.0.0\n"),
        "analytics": ({}, good_deps + "+--- io.sentry:sentry-android:7.0.0\n"),
        # The allowlist: a group nobody listed fails, however harmless it looks.
        "unknown group": ({}, good_deps + "+--- com.example:library:1.0\n"),
        "unknown nested": ({}, good_deps + "|    \\--- org.apache.commons:commons-lang3:3.12\n"),
        "lookalike prefix": ({}, good_deps + "+--- androidxevil:core:1.0\n"),
        "lookalike squareup": ({}, good_deps + "+--- com.squareupevil:okhttp:1.0\n"),
        "allowed name inside": ({}, good_deps + "+--- evil.androidx:core:1.0\n"),
        "google group not listed": ({}, good_deps + "+--- com.google.android.datatransport:transport-api:3.0.0\n"),
        "other google group": ({}, good_deps + "+--- com.google.android.material:material:1.12.0\n"),
        "empty deps": ({}, "nothing here\n"),
    }
    for name, (files, deps) in bad_cases.items():
        if not run(files, deps):
            failures.append(f"not rejected: {name}")
    for f in failures:
        print("check_android_app self-test FAILED:", f, file=sys.stderr)
    if failures:
        return 1
    print(f"check_android_app self-test: OK ({1 + len(bad_cases)} cases)")
    return 0


def main():
    if sys.argv[1:] == ["--self-test"]:
        return self_test()
    if len(sys.argv) != 3:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    errors = check_deps(sys.argv[2]) + check_sources(sys.argv[1])
    for e in errors:
        print("check_android_app:", e, file=sys.stderr)
    if errors:
        return 1
    print("check_android_app: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
