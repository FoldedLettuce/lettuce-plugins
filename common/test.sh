#!/usr/bin/env bash
# tests the version check with a plain JDK
set -euo pipefail
cd "$(dirname "$0")"
out=$(mktemp -d)
javac -d "$out" src/xyz/foldedlettuce/common/Versions.java test/VersionsTest.java
java -cp "$out" xyz.foldedlettuce.common.VersionsTest
