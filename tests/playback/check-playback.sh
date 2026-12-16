#!/usr/bin/env bash
# 播放链路回归：不靠显示器、不靠人眼，验「元数据识别」这一层。
#
# 以前 HDR10 / HLG / 硬解类型只记录在 docs/DECODE.md 的一次人工验收里，
# 换 mpv 版本或改颜色映射没人发现。这里把 A 轮（元数据）做成可重复断言，
# 目视和听感仍留人工验收。
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
MPV=${MPV:-$ROOT/prefix/bin/mpv}
DIR=${1:-$ROOT/tests/playback/samples}

[ -x "$MPV" ] || { echo "找不到 mpv：$MPV（先跑 scripts/build-deps-macos.sh）" >&2; exit 1; }
[ -d "$DIR" ] || { echo "找不到样片目录：$DIR（先跑 tests/playback/gen-samples.sh）" >&2; exit 1; }

pass=0
fail=0
missing=0

probe() {  # <文件> <期望 primaries> <期望 transfer>
    local f=$1 want_prim=$2 want_trc=$3 out prim trc name
    name=$(basename "$f")
    if [ ! -f "$f" ]; then
        printf '%-16s SKIP  样片缺失\n' "$name"
        missing=$((missing + 1))
        return
    fi
    out=$("$MPV" --no-config --vo=null --ao=null --frames=5 \
        --term-playing-msg='P=primaries=${video-params/primaries} G=${video-params/gamma}' \
        "$f" 2>&1 | grep -m1 '^P=' || true)
    prim=$(printf '%s' "$out" | sed -n 's/.*primaries=\([^ ]*\).*/\1/p')
    trc=$(printf '%s' "$out" | sed -n 's/.*G=\([^ ]*\).*/\1/p')
    if [ "$prim" = "$want_prim" ] && [ "$trc" = "$want_trc" ]; then
        printf '%-16s OK    %s / %s\n' "$name" "$prim" "$trc"
        pass=$((pass + 1))
    else
        printf '%-16s FAIL  期望 %s / %s，实际 %s / %s\n' "$name" "$want_prim" "$want_trc" "${prim:-无}" "${trc:-无}"
        fail=$((fail + 1))
    fi
}

echo "== 元数据识别 =="
probe "$DIR/sdr-h264.mp4"   bt.709  bt.1886
probe "$DIR/sdr-hevc.mkv"   bt.709  bt.1886
probe "$DIR/hdr10-hevc.mkv" bt.2020 pq
probe "$DIR/hlg-hevc.mkv"   bt.2020 hlg

echo
echo "== 纯解码吞吐（信息项，不设阈值）=="
for f in "$DIR"/*.mkv "$DIR"/*.mp4; do
    [ -f "$f" ] || continue
    t0=$(perl -MTime::HiRes=time -e 'printf "%.0f", time*1000')
    "$MPV" --no-config --untimed --vo=null --ao=null --frames=60 --msg-level=all=no "$f" >/dev/null 2>&1 || true
    t1=$(perl -MTime::HiRes=time -e 'printf "%.0f", time*1000')
    ms=$((t1 - t0))
    if [ "$ms" -gt 0 ]; then
        printf '%-16s %s ms / 60 帧\n' "$(basename "$f")" "$ms"
    fi
done

echo
if [ "$fail" -ne 0 ]; then
    echo "失败 $fail 项，通过 $pass 项"
    exit 1
fi
if [ "$missing" -ne 0 ]; then
    echo "全部通过（$pass 项，另有 $missing 项样片缺失）"
else
    echo "全部通过（$pass 项）"
fi
