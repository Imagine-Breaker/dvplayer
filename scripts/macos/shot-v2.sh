#!/usr/bin/env bash
# v2 外壳截图巡检（docs/UI-DESIGN.md §6）。
# 用法：bash scripts/macos/shot-v2.sh [输出目录]
# 依赖已构建的 build/DV Player.app；会临时改设置里的 railPinned / lastSourceId，跑完还原。
set -euo pipefail
cd "$(dirname "$0")/../.."
OUT=${1:-/private/var/folders/yv/rzq878d168l8ysh97hdg0jn80000gn/T/opencode/dvshots-v2}
BIN="apps/macos/DvPlayer/build/DV Player.app/Contents/MacOS/DV Player"
# 主配置文件名和界面里那个词一致，脚本里不写死，按「非缓存那几个」找主配置。
CONF=$(ls "$HOME/Library/Application Support/DvPlayer/" | grep -vE "^(daily|local-|trakt|skip-)" | head -1)
CONF="$HOME/Library/Application Support/DvPlayer/$CONF"
mkdir -p "$OUT"

BACKUP=$(mktemp)
cp "$CONF" "$BACKUP"
trap 'cp "$BACKUP" "$CONF"' EXIT

FNOS_ID=$(python3 -c "
import json,os
d=json.load(open(os.path.expanduser('$CONF')))
print(next(s['id'] for s in d['sources'] if s['kind']=='fnos'))")

# set_config <railPinned true|false> [lastSourceId]
set_config() {
  python3 - "$CONF" "$1" "${2:-}" <<'PY'
import json, sys
path, pinned, source = sys.argv[1], sys.argv[2] == "true", sys.argv[3]
d = json.load(open(path))
d["railPinned"] = pinned
if source:
    d["lastSourceId"] = source
json.dump(d, open(path, "w"), ensure_ascii=False, indent=2)
PY
}

# shot <名字> <delay秒> [额外 env...]
shot() {
  local name=$1 delay=$2
  shift 2
  echo "== $name"
  env "$@" DVPLAYER_SHOT="$OUT/$name.png" DVPLAYER_SHOT_DELAY="$delay" \
      DVPLAYER_EXIT=1 "$BIN" >/dev/null 2>&1 || true
}

# 单源（飞牛）首页：Hero 有横版图，够快
set_config false "$FNOS_ID"
shot 20-home-fnos-dark     26 DVPLAYER_PAGE=home DVPLAYER_APPEARANCE=dark
shot 21-home-fnos-light    26 DVPLAYER_PAGE=home DVPLAYER_APPEARANCE=light
shot 22-home-fnos-hover    26 DVPLAYER_PAGE=home DVPLAYER_APPEARANCE=dark DVPLAYER_HERO_HOVER=1

# 钉住展开（同一单源，Hero 透色对照）
set_config true "$FNOS_ID"
shot 23-home-fnos-pinned-dark  26 DVPLAYER_PAGE=home DVPLAYER_APPEARANCE=dark
shot 24-home-fnos-pinned-light 26 DVPLAYER_PAGE=home DVPLAYER_APPEARANCE=light

# 全部源（跨源聚合，慢，延迟加长）
set_config false all
shot 25-home-all-dark      50 DVPLAYER_PAGE=home DVPLAYER_APPEARANCE=dark
shot 26-home-all-light     50 DVPLAYER_PAGE=home DVPLAYER_APPEARANCE=light

# 其余页面（外壳回归，不需要库数据，快）
for page in daily records search settings sources; do
  shot "30-$page-dark"  6 DVPLAYER_PAGE=$page DVPLAYER_APPEARANCE=dark
  shot "31-$page-light" 6 DVPLAYER_PAGE=$page DVPLAYER_APPEARANCE=light
done

ls -la "$OUT"
