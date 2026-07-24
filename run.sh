#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
TOOLS="$ROOT/.tools"
JDK_HOME=$(ls -d "$TOOLS"/jdk-17*/Contents/Home 2>/dev/null | head -1 || true)
if [ -n "${JDK_HOME:-}" ]; then
  export JAVA_HOME="$JDK_HOME"
  export PATH="$JAVA_HOME/bin:$TOOLS/apache-maven-3.9.9/bin:${PATH:-}"
fi

if [ -f "$ROOT/.env" ]; then
  set -a
  # shellcheck disable=SC1091
  source "$ROOT/.env"
  set +a
  echo "Loaded .env (LLM_BASE_URL=${LLM_BASE_URL:-unset}, LLM_MODEL=${LLM_MODEL:-unset})"
else
  echo "WARN: 未找到 .env，将使用占位 Key（对话走本地降级）。请 cp .env.example .env 并填写真实 LLM_API_KEY"
fi

if [ -z "${LLM_API_KEY:-}" ] || [[ "${LLM_API_KEY}" == *"placeholder"* ]]; then
  echo "WARN: LLM_API_KEY 未配置或仍是 placeholder，聊天将使用本地降级模式"
fi

cd "$ROOT"
exec mvn spring-boot:run
