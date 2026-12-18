#!/bin/bash
# 上传 APK 到蒲公英（bootstrap 与发版都走这个）。
# 用法：./upload-pgyer.sh <apk-path> [更新说明]
# 密钥分离（全局配置，仓库外）：
#   - 上传写入：~/.config/pgyer/upload-key 的 PGYER_UPLOAD_API_KEY（完整权限，不进任何仓库/APK）
#   - App 内检查更新：adbswitch/pgyer.properties 的只读 Key（构建注入 BuildConfig，不动）
set -euo pipefail

APK="${1:?用法: $0 <apk-path> [更新说明]}"
UPDATE_DESC="${2:-}"
HERE="$(cd "$(dirname "$0")" && pwd)"
GLOBAL_KEY="$HOME/.config/pgyer/upload-key"
APP_PROPS="$HERE/adbswitch/pgyer.properties"
if [ ! -f "$GLOBAL_KEY" ]; then
  echo "找不到 $GLOBAL_KEY（创建并填入 PGYER_UPLOAD_API_KEY，chmod 600）" >&2
  exit 1
fi
if [ ! -f "$APP_PROPS" ]; then
  echo "找不到 $APP_PROPS（从 adbswitch/pgyer.properties.example 复制并填值）" >&2
  exit 1
fi
PGYER_API_KEY="$(grep '^PGYER_UPLOAD_API_KEY=' "$GLOBAL_KEY" | cut -d= -f2-)"
PGYER_APP_KEY="$(grep '^PGYER_APP_KEY=' "$APP_PROPS"  | cut -d= -f2-)"
if [ -z "$PGYER_API_KEY" ] || [ -z "$PGYER_APP_KEY" ]; then
  echo "缺少 PGYER_UPLOAD_API_KEY（~/.config/pgyer/upload-key）或 PGYER_APP_KEY（pgyer.properties）" >&2
  exit 1
fi

echo "==> 上传 $APK 到蒲公英"
# 字段名必须是 buildUpdateDescription：蒲公英 v2 上传接口没有 updateDescription，
# 传错名字不会报错，但版本更新说明会静默存成空串（1.0.4 首次上传踩到）。
curl -# -F "_api_key=$PGYER_API_KEY" \
     -F "appKey=$PGYER_APP_KEY" \
     -F "file=@$APK" \
     -F "buildUpdateDescription=${UPDATE_DESC}" \
     https://www.pgyer.com/apiv2/app/upload
echo
echo "==> 上传完成。到蒲公英后台确认版本；安装页短链回填 UpdateConfig.PGYER_PAGE_URL"
