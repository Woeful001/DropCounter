#!/usr/bin/env bash
# 一键推送：用 PAT 创建（若不存在）并推送仓库，不把 token 写进 .git/config。
# 用法：
#   GITHUB_TOKEN=ghp_xxx bash tools/push_github.sh            # 仓库名默认 DropCounter
#   GITHUB_TOKEN=ghp_xxx bash tools/push_github.sh drop-counter
set -euo pipefail

PROJ="$(cd "$(dirname "$0")/.." && pwd)"
cd "$PROJ"

OWNER="Woeful001"
REPO="${1:-DropCounter}"
TOKEN="${GITHUB_TOKEN:-${GH_TOKEN:-}}"

if [ -z "$TOKEN" ]; then
  echo "缺少 token：GITHUB_TOKEN=xxx bash tools/push_github.sh" >&2
  exit 1
fi

API="https://api.github.com"
TMP="$(mktemp)"

code=$(curl -s -o "$TMP" -w '%{http_code}' \
  -H "Authorization: Bearer $TOKEN" \
  -H "Accept: application/vnd.github+json" \
  "$API/repos/$OWNER/$REPO")

if [ "$code" = "404" ]; then
  echo "仓库 $OWNER/$REPO 不存在，创建中…"
  c2=$(curl -s -o "$TMP" -w '%{http_code}' -X POST \
    -H "Authorization: Bearer $TOKEN" \
    -H "Accept: application/vnd.github+json" \
    -d "{\"name\":\"$REPO\",\"private\":false,\"description\":\"摔机计数器：用加速度计统计手机摔落次数，静默/确认双模式\"}" \
    "$API/user/repos")
  if [ "$c2" != "201" ]; then
    echo "创建失败 HTTP $c2：" >&2
    head -c 400 "$TMP" >&2
    exit 1
  fi
  echo "创建成功"
elif [ "$code" != "200" ]; then
  echo "校验仓库失败 HTTP $code：" >&2
  head -c 400 "$TMP" >&2
  exit 1
fi

git remote remove origin 2>/dev/null || true
git remote add origin "https://github.com/$OWNER/$REPO.git"

echo "推送 main…"
git -c credential.helper= push \
  "https://x-access-token:$TOKEN@github.com/$OWNER/$REPO.git" main:main

echo "完成：https://github.com/$OWNER/$REPO"
echo "提交：$(git log --oneline -1)"
