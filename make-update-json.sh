#!/bin/bash
# 生成 update/update.json（含 sha256，供完整链路测试：下载→sha256 校验→安装器）。
# 用法：./make-update-json.sh <apk-path> <versionCode> <versionName> [notes] [backupApkUrl]
# 例：  ./make-update-json.sh app-release.apk 9 1.1.3 "修复..." "https://gitee.com/.../xxx.apk"
# 产物：update/update.json，并打印 GITHUB_UPDATE_JSON_URL / GITHUB_RELEASES_URL 供回填 UpdateConfig。
# 说明：backupApkUrl 是末位备用直链（Gitee 镜像），只在主直链全部失败后才会用到，不参与测速。
set -euo pipefail

APK="${1:?用法: $0 <apk-path> <versionCode> <versionName> [notes] [backupApkUrl]}"
VC="${2:?versionCode}"
VN="${3:?versionName}"
NOTES="${4:-}"
BACKUP="${5:-}"

SHA="$(shasum -a 256 "$APK" | awk '{print $1}')"
APK_NAME="$(basename "$APK")"
TAG="v$VN"
OWNER_REPO="gaoyilun/adbSwitch"   # 若仓库路径不同请改这一行
APK_URL="https://github.com/$OWNER_REPO/releases/download/$TAG/$APK_NAME"
JSON_URL="https://raw.githubusercontent.com/$OWNER_REPO/main/update/update.json"
REL_URL="https://github.com/$OWNER_REPO/releases"

HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="$HERE/update/update.json"
mkdir -p "$(dirname "$OUT")"

# 用 python 拼 JSON：notes 里出现双引号/反斜杠时，手写 heredoc 会生成非法 JSON
python3 - "$OUT" "$VC" "$VN" "$NOTES" "$APK_URL" "$REL_URL" "$SHA" "$BACKUP" <<'PY'
import json, sys

out, vc, vn, notes, apk_url, rel_url, sha, backup = sys.argv[1:9]
data = {
    "versionCode": int(vc),
    "versionName": vn,
    "notes": notes,
    "mandatory": False,
    "apkUrl": apk_url,
    "backupApkUrl": backup.strip(),
    "fallbackUrl": rel_url,
    "sha256": sha,
}
if not data["backupApkUrl"]:
    del data["backupApkUrl"]
open(out, "w", encoding="utf-8").write(
    json.dumps(data, ensure_ascii=False, indent=2) + "\n")
PY

echo "==> 已写入 $OUT"
echo "sha256               = $SHA"
echo "GITHUB_UPDATE_JSON_URL = $JSON_URL"
echo "GITHUB_RELEASES_URL    = $REL_URL"
echo
echo "下一步："
echo "  1) git add update/update.json && git commit && git push 到 main（raw 直链才会生效）"
echo "  2) 在 GitHub / Gitee 创建 Release ${TAG}，上传同名 APK（${APK_NAME}）"
echo "  3) 跑 ./upload-pgyer.sh 把同款 APK 也传到蒲公英（双通道并行检测；同版本时两条直链一起交给下载器测速择优）"
