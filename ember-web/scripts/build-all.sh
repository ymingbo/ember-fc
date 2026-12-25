#!/bin/bash
# ------------------------------------------------------------------------
# 名称：build-all.sh
# 说明：完整构建：WASM + 前端
# 用法：./scripts/build-all.sh
# ------------------------------------------------------------------------

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
# 项目根目录（env.sh 在这里）
REPO_ROOT="$(cd "$PROJECT_ROOT/.." && pwd)"

# 加载 Emscripten 工具链环境。
# 之前这个脚本靠调用方先 source env.sh，否则 build-wasm.sh 报「找不到 emcmake」
# 且整条构建链断掉（2026-12-22 隔离测试从零构建时实测）。
# env.sh 用 bash 语法（本机默认 shell 是 dash），所以用 bash 显式加载。
if ! command -v emcmake >/dev/null 2>&1; then
  if [ -f "$REPO_ROOT/env.sh" ]; then
    echo "==> 加载 Emscripten 环境（$REPO_ROOT/env.sh）"
    # shellcheck disable=SC1090
    source "$REPO_ROOT/env.sh"
  fi
fi
if ! command -v emcmake >/dev/null 2>&1; then
  echo "错误：找不到 emcmake，且无法通过 env.sh 加载。" >&2
  echo "请检查 EMBER_EMSDK 环境变量，或 /app/working/tools/emsdk-gitcode 是否存在。" >&2
  exit 1
fi

echo "========================================"
echo "Ember Web - 完整构建"
echo "========================================"

# 1. 构建 WASM
echo ""
echo "=== 步骤 1/2: 构建 WASM ==="
bash "$SCRIPT_DIR/build-wasm.sh" Release

# 2. 构建前端
echo ""
echo "=== 步骤 2/2: 构建前端 ==="
cd "$PROJECT_ROOT/web"

# 依赖安装：必须显式带上 devDependencies。
# 本机 NODE_ENV=production，npm 会默认 omit=dev —— 那样装出来的 node_modules
# 缺 vite/typescript，`npm run build` 直接报 "tsc: not found"（2026-12-22 隔离测试实测）。
# 只看 node_modules 目录是否存在也不够：目录在但内容不全时不会重装。
if [ ! -x "node_modules/.bin/tsc" ] || [ ! -x "node_modules/.bin/vite" ]; then
  echo "安装依赖（含 devDependencies）..."
  NODE_ENV=development npm ci --include=dev || NODE_ENV=development npm install --include=dev
fi

echo "构建前端..."
# 构建本身要 NODE_ENV=production，否则 Vite 不做 tree-shaking/minify，
# 产物会从 ~355KB 膨胀到 ~596KB（2026-12-22 实测）。
# 所以这里与上面的安装分开设：装依赖用 development，构建用 production。
#
# EMBER_RELEASE=1 时 vite.config.ts 注入 __EMBER_RELEASE__='1'，
# 关于框显示纯发布号（v1.5.1）；不设则显示测试版号（v1.5.1-test-w3.17.41）。
# 正式发布构建请用：EMBER_RELEASE=1 ./scripts/build-all.sh
NODE_ENV=production EMBER_RELEASE="${EMBER_RELEASE:-0}" npm run build

echo ""
echo "========================================"
echo "全部构建完成！"
echo "前端输出: $PROJECT_ROOT/web/dist"
echo "部署方式: 将 dist/ 目录部署到任意静态文件服务器"
echo "========================================"
