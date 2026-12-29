#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
jar="${JSON_JAR:-$temp/json.jar}"
if [[ ! -s "$jar" ]]; then
  curl -fsSL 'https://repo.maven.apache.org/maven2/org/json/json/20261213/json-20261213.jar' -o "$jar"
fi
expected_sha=a7c05b8479650a14f0cd84efc117682b942d911306960c078f4c4d2cfec31a5c
if command -v sha256sum >/dev/null; then actual_sha="$(sha256sum "$jar" | awk '{print $1}')"; else actual_sha="$(shasum -a 256 "$jar" | awk '{print $1}')"; fi
[[ "$actual_sha" == "$expected_sha" ]] || { echo "Test JSON dependency checksum mismatch" >&2; exit 1; }
src=app/src/main/java/io/github/kiwedmix/replay
javac --release 17 -cp "$jar" -d "$temp" "$src/Story.java" "$src/MemoryNote.java" "$src/MemoryContext.java" "$src/Models.java" "$src/ChatGPTSession.java" "$src/JsonGuard.java" "$src/Backlog.java" "$src/Appearance.java" "$src/StoryEditor.java" "$src/StoryMarkup.java" tests/ReplayTest.java tests/ChatGPTSessionTest.java tests/JsonGuardTest.java
java -cp "$temp:$jar" io.github.kiwedmix.replay.ReplayTest

java -cp "$temp:$jar" io.github.kiwedmix.replay.ChatGPTSessionTest

java -cp "$temp:$jar" io.github.kiwedmix.replay.JsonGuardTest
