#!/usr/bin/env bash
# tests the sleep/wake logic with a plain JDK
set -euo pipefail
cd "$(dirname "$0")"
out=$(mktemp -d)
javac -d "$out" src/main/java/xyz/foldedlettuce/lettucesleep/SleepManager.java src/main/java/xyz/foldedlettuce/lettucesleep/NetworkRestart.java test/xyz/foldedlettuce/lettucesleep/SleepTest.java
java -cp "$out" xyz.foldedlettuce.lettucesleep.SleepTest
