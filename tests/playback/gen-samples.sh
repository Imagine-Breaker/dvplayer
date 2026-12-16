#!/usr/bin/env bash
# 生成播放链路回归用的合成样片（几十 KB，秒级重建）。
#
# 为什么不用真片：仓库不能放版权素材。而这里要验的是「元数据识别」——
# 320x180 的 HDR10 / HLG 片和 4K 真片在 primaries / transfer 上是等价的。
#
# 编码用系统 ffmpeg（需要 libx265）；播放验证用仓库自建的 prefix/bin/mpv。
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${1:-$ROOT/tests/playback/samples}
GEN_FFMPEG=${GEN_FFMPEG:-ffmpeg}

if ! "$GEN_FFMPEG" -hide_banner -loglevel error -encoders | grep -q libx265; then
    echo "需要带 libx265 的 ffmpeg（可用 GEN_FFMPEG 指定）" >&2
    exit 1
fi

mkdir -p "$OUT"

echo "生成 SDR H.264…"
"$GEN_FFMPEG" -hide_banner -loglevel error -y \
    -f lavfi -i testsrc2=size=320x180:rate=30:duration=2 \
    -c:v libx264 -pix_fmt yuv420p \
    -color_primaries bt709 -color_trc bt709 -colorspace bt709 \
    "$OUT/sdr-h264.mp4"

echo "生成 SDR HEVC…"
"$GEN_FFMPEG" -hide_banner -loglevel error -y \
    -f lavfi -i testsrc2=size=320x180:rate=30:duration=2 \
    -c:v libx265 -pix_fmt yuv420p \
    -color_primaries bt709 -color_trc bt709 -colorspace bt709 \
    "$OUT/sdr-hevc.mkv"

echo "生成 HDR10（PQ + BT.2020 + ST2094 静态元数据）…"
"$GEN_FFMPEG" -hide_banner -loglevel error -y \
    -f lavfi -i testsrc2=size=320x180:rate=30:duration=2 \
    -vf format=yuv420p10le -c:v libx265 \
    -color_primaries bt2020 -color_trc smpte2084 -colorspace bt2020nc \
    -x265-params 'hdr-opt=1:repeat-headers=1:colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc:master-display=G(13250,34500)B(7500,3000)R(34000,16000)WP(15635,16450)L(10000000,1):max-cll=1000,400' \
    "$OUT/hdr10-hevc.mkv"

echo "生成 HLG（ARIB STD-B67）…"
"$GEN_FFMPEG" -hide_banner -loglevel error -y \
    -f lavfi -i testsrc2=size=320x180:rate=30:duration=2 \
    -vf format=yuv420p10le -c:v libx265 \
    -color_primaries bt2020 -color_trc arib-std-b67 -colorspace bt2020nc \
    -x265-params 'colorprim=bt2020:transfer=arib-std-b67:colormatrix=bt2020nc' \
    "$OUT/hlg-hevc.mkv"

echo
ls -1 "$OUT"
