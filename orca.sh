#!/usr/bin/env bash
set -euo pipefail

# Orca 작업 트리 준비. 서버 실행과 테스트는 하지 않는다.
cd "${ORCA_WORKTREE_PATH:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
worktree="$(pwd -P)"
root="${ORCA_ROOT_PATH:-}"

echo "[orca] setup: ${worktree}"

# git에 없는 .env는 기본 체크아웃에서 가져온다.
if [[ -n "${root}" && -d "${root}" && "$(cd "${root}" && pwd -P)" != "${worktree}" ]]; then
  for rel in python/.env .env; do
    if [[ -f "${root}/${rel}" && ! -e "${rel}" ]]; then
      cp "${root}/${rel}" "${rel}"
      echo "[orca] ${rel} 복사"
    fi
  done
fi

if [[ ! -f python/.env && ! -f .env ]]; then
  echo "[orca] .env 가 없습니다. 분석 API를 쓰려면 python/.env.example 을 참고해 GPT_API_KEY 를 설정하세요." >&2
fi

if ! command -v uv >/dev/null 2>&1; then
  echo "[orca] uv 가 없어 의존성을 설치할 수 없습니다." >&2
  exit 1
fi

(cd python && uv sync --frozen)
echo "[orca] 의존성 설치 완료"
