#!/usr/bin/env bash
# Runs the standalone Swift regression checks in tests/. Each file names the app sources it needs
# in a "// Run with swiftc <sources> -o <binary>" line; this script compiles and runs each one.
# No simulator, network or PBX is needed. Used by .github/workflows/mobile-ci.yml.
set -euo pipefail
cd "$(dirname "$0")/.."

out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
failed=0
for test in tests/*.swift; do
    name="$(basename "$test" .swift)"
    line="$(grep -m1 '^// Run with swiftc ' "$test" || true)"
    if [[ -z "$line" ]]; then
        echo "::error file=yeyofone-ios/$test::Missing '// Run with swiftc <sources> -o <binary>' line"
        failed=1
        continue
    fi
    # Sources are everything between "swiftc" and "-o".
    sources="${line#// Run with swiftc }"
    sources="${sources%% -o *}"
    echo "── $name"
    # shellcheck disable=SC2086 # the source list is meant to split into separate paths
    if ! swiftc $sources -o "$out/$name"; then
        echo "::error file=yeyofone-ios/$test::$name failed to compile"
        failed=1
        continue
    fi
    if ! "$out/$name"; then
        echo "::error file=yeyofone-ios/$test::$name failed"
        failed=1
    fi
done
exit "$failed"
