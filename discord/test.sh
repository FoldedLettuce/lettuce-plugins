#!/usr/bin/env bash
# Runs the ticket flow against a fake Discord. Needs a JDK and a Gson jar (Velocity bundles Gson at runtime).
set -euo pipefail
cd "$(dirname "$0")"
OUT=$(mktemp -d)
GSON="${GSON_JAR:-}"
if [ -z "$GSON" ]; then
  GSON="$OUT/gson.jar"
  curl -fsSL --retry 6 --retry-delay 10 --retry-all-errors -o "$GSON" https://repo1.maven.org/maven2/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar
fi
SRC=src/main/java/xyz/foldedlettuce/lettucediscord
javac -d "$OUT" -cp "$GSON" "$SRC/DiscordApi.java" "$SRC/Gateway.java" "$SRC/Tickets.java" "$SRC/Bridge.java" "$SRC/Whitelist.java" "$SRC/Welcome.java" "$SRC/LogChannel.java" "$SRC/Setup.java" "$SRC/PlayerBoard.java" "$SRC/LinkCodes.java" "$SRC/AuditLog.java" test/xyz/foldedlettuce/lettucediscord/AuditLogTest.java test/xyz/foldedlettuce/lettucediscord/BridgeTest.java ../common/src/xyz/foldedlettuce/common/ChatFilter.java test/xyz/foldedlettuce/lettucediscord/TicketsTest.java
java -cp "$OUT:$GSON" xyz.foldedlettuce.lettucediscord.TicketsTest
java -cp "$OUT:$GSON" xyz.foldedlettuce.lettucediscord.AuditLogTest
java -cp "$OUT:$GSON" xyz.foldedlettuce.lettucediscord.BridgeTest
