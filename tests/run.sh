#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
jar="${JSON_JAR:-$temp/json.jar}"
if [[ ! -s "$jar" ]]; then
  curl -fsSL 'https://repo.maven.apache.org/maven2/org/json/json/20250517/json-20250517.jar' -o "$jar"
fi
src=app/src/main/java/io/github/kiwedmix/replay
javac --release 17 -cp "$jar" -d "$temp" "$src/Story.java" "$src/MemoryNote.java" "$src/MemoryContext.java" "$src/Models.java" "$src/ChatGPTSession.java" "$src/Backlog.java" "$src/Appearance.java" "$src/StoryEditor.java" "$src/StoryMarkup.java" tests/ReplayTest.java tests/ChatGPTSessionTest.java
java -cp "$temp:$jar" io.github.kiwedmix.replay.ReplayTest

java -cp "$temp:$jar" io.github.kiwedmix.replay.ChatGPTSessionTest
