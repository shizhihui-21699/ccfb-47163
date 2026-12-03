#!/usr/bin/env bash
# 纯 JDK 构建，零外部依赖。自动探测 Homebrew/系统 JDK。
set -euo pipefail
cd "$(dirname "$0")"

if [ -z "${JAVA_HOME:-}" ]; then
  for candidate in \
    /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
    /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
    /usr/lib/jvm/default-java; do
    if [ -x "$candidate/bin/javac" ]; then export JAVA_HOME="$candidate"; break; fi
  done
fi
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  echo "未找到 JDK，请设置 JAVA_HOME" >&2; exit 1
fi
echo "使用 JDK: $JAVA_HOME"
"$JAVA_HOME/bin/java" -version

rm -rf classes
mkdir -p classes
find src -name '*.java' > sources.txt
"$JAVA_HOME/bin/javac" -Xlint:all -d classes @sources.txt
rm -f sources.txt
echo "编译完成 -> classes/"
