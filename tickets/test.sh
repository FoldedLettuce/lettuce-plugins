#!/usr/bin/env bash
# Runs the ticket flow against a fake Discord. Needs a JDK and a Gson jar (Velocity bundles Gson at runtime).
set -euo pipefail
cd "$(dirname "$0")"
OUT=$(mktemp -d)
GSON="${GSON_JAR:-}"
if [ -z "$GSON" ]; then
  GSON="$OUT/gson.jar"
  curl -fsSL -o "$GSON" https://repo1.maven.org/maven2/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar
fi
SRC=src/main/java/xyz/foldedlettuce/lettucetickets
javac -d "$OUT" -cp "$GSON" "$SRC/Discord.java" "$SRC/Gateway.java" "$SRC/Tickets.java" test/xyz/foldedlettuce/lettucetickets/TicketsTest.java
java -cp "$OUT:$GSON" xyz.foldedlettuce.lettucetickets.TicketsTest
