#!/bin/bash
# 运行通风解算服务：
#   ./run.sh demo                 端到端演示并生成 output/ 报告
#   ./run.sh serve [port]         启动 REST 服务 + 仪表盘（默认 8080）
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JDK_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
JAVA="$JDK_HOME/bin/java"

if [ ! -d "$ROOT/build/classes" ]; then
  "$ROOT/build.sh"
fi

cd "$ROOT"
CMD="${1:-demo}"
case "$CMD" in
  demo)
    exec "$JAVA" -Dfile.encoding=UTF-8 -cp "$ROOT/build/classes" com.qingling.vent.Main demo "${2:-data/qingling-mine.json}"
    ;;
  serve)
    PORT="${2:-8080}"
    exec "$JAVA" -Dfile.encoding=UTF-8 -cp "$ROOT/build/classes" com.qingling.vent.Main serve "$PORT" "data/qingling-mine.json"
    ;;
  *)
    echo "usage: ./run.sh [demo|serve] [port-or-data]" >&2
    exit 2
    ;;
esac
