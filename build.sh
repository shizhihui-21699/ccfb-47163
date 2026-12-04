#!/bin/bash
# Zero-dependency build: compiles main + self-test with JDK 17+ (Homebrew OpenJDK 17 by default).
# Usage: ./build.sh [test]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JDK_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
JAVAC="$JDK_HOME/bin/javac"
JAVA="$JDK_HOME/bin/java"

if [ ! -x "$JAVAC" ]; then
  echo "ERROR: javac not found at $JAVAC ; set JAVA_HOME to a JDK 17+." >&2
  exit 1
fi

OUT="$ROOT/build/classes"
TESTOUT="$ROOT/build/test-classes"
rm -rf "$ROOT/build"
mkdir -p "$OUT" "$TESTOUT"

echo "== Compiling main sources =="
find "$ROOT/src/main/java" -name '*.java' > "$ROOT/build/main-sources.txt"
"$JAVAC" -encoding UTF-8 -d "$OUT" @"$ROOT/build/main-sources.txt"

if [ -d "$ROOT/src/main/resources" ]; then
  cp -R "$ROOT/src/main/resources/." "$OUT/"
fi
# 让 classpath 回退加载（Main/自检在任意工作目录下都能找到虚构矿数据）
if [ -f "$ROOT/data/qingling-mine.json" ]; then
  mkdir -p "$OUT/data"
  cp "$ROOT/data/qingling-mine.json" "$OUT/data/"
fi

if [ -d "$ROOT/src/test/java" ]; then
  echo "== Compiling self-test =="
  find "$ROOT/src/test/java" -name '*.java' > "$ROOT/build/test-sources.txt"
  "$JAVAC" -encoding UTF-8 -cp "$OUT" -d "$TESTOUT" @"$ROOT/build/test-sources.txt"
fi

echo "BUILD OK"

if [ "${1:-}" = "test" ]; then
  echo "== Running self-test =="
  "$JAVA" -Dfile.encoding=UTF-8 -cp "$OUT:$TESTOUT" com.qingling.vent.SelfTest
fi
