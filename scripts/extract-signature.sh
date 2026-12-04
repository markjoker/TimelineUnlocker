#!/usr/bin/env bash
# 从 Google 地图安装包提取时间轴入口签名。详见 extract_signature.py 顶部说明。
# 用法: ./scripts/extract-signature.sh <地图的 base.apk 或 .apkm>
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
exec python3 "$here/extract_signature.py" "$@"
