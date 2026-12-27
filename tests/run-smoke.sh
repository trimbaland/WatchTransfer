#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
if command -v javac >/dev/null; then compiler=(javac); else compiler=(java -m jdk.compiler/com.sun.tools.javac.Main); fi
"${compiler[@]}" -source 17 -target 17 -d "$tmp" app/src/main/java/com/watchtransfer/app/TransferCore.java app/src/main/java/com/watchtransfer/app/RetainedRsaKey.java app/src/main/java/com/watchtransfer/app/WatchFlow.java app/src/main/java/com/watchtransfer/app/Operation.java tests/Smoke.java
java -cp "$tmp" com.watchtransfer.app.Smoke
