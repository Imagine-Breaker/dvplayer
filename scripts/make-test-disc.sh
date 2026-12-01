#!/bin/bash
#
# 生成一张双标题的测试原盘 ISO（只在 macOS 上验证用）。
#
# 正片 20 秒、花絮 8 秒，正好覆盖：
#   - 打开直接播默认标题（20 秒的正片，不是第一条花絮）
#   - 播放器右侧「标题」面板（正片在前、花絮在后）
#   - 切标题 / 播完关窗
#   - Windows 端 `bd://` / `--disc-menu`（libbluray 只认完整的 BDMV 结构）
#
# 盘里除了两条 playlist，还要有 libbluray 真正读的另外几样东西：
#   - BDMV/index.bdmv          盘索引（first play / top menu / 标题表）
#   - BDMV/MovieObject.bdmv    HDMV 导航命令（first play 去播正片）
#   - BDMV/CLIPINF/*.clpi      每条 clip 的包数（mpv 靠它算播放区间）
# 少了这些，libbluray 会认为不是蓝光（`Couldn't open Blu-ray device`）。
#
# 用法：scripts/make-test-disc.sh [输出目录]
# 输出：<输出目录>/disc-test.iso
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:-${TMPDIR:-/tmp}/dvplayer-test-disc}"
FFMPEG="$ROOT/prefix/bin/ffmpeg"

if [ ! -x "$FFMPEG" ]; then
    echo "找不到 ffmpeg：${FFMPEG}（先跑 scripts/build-deps-macos.sh）" >&2
    exit 1
fi

# 不要 rm -rf "$OUT"：OUT 是用户给的路径，`make-test-disc.sh .` 或 `~/Movies`
# 会把整个目录删掉。盘结构放临时目录里，最后只替换 $OUT 下的这一个 ISO。
mkdir -p "$OUT"
ISO="$OUT/disc-test.iso"

# 只删这一个产物（不碰用户目录）：hdiutil 对已存在的输出会直接失败，
# 而这脚本本来就是反复生成测试盘用的。
rm -f "$ISO"

WORK="$(mktemp -d "${TMPDIR:-/tmp}/dvplayer-disc.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

mkdir -p "$WORK/BDMV/PLAYLIST" "$WORK/BDMV/STREAM" "$WORK/BDMV/CLIPINF" \
         "$WORK/BDMV/META/DL"

# 两段 mpegts 当 m2ts；测试盘只需要 mpv 能解码。
# 文件名以 .m2ts 结尾，ffmpeg 的 mpegts 封装会自动按蓝光格式写
# （每 188 字节 TS 包前加 4 字节 TP_extra_header，即 192 字节源包）。
"$FFMPEG" -hide_banner -loglevel error \
    -f lavfi -i "testsrc2=size=480x270:rate=25" -t 20 \
    -c:v mpeg2video -b:v 2M -f mpegts "$WORK/BDMV/STREAM/00001.m2ts"
"$FFMPEG" -hide_banner -loglevel error \
    -f lavfi -i "testsrc2=size=480x270:rate=25" -t 8 \
    -c:v mpeg2video -b:v 2M -f mpegts "$WORK/BDMV/STREAM/00002.m2ts"

python3 - "$WORK" <<'PY'
import pathlib
import struct
import sys

root = pathlib.Path(sys.argv[1])

# 两条标题：编号、素材、时长（秒）、HDMV movie object 编号。
TITLES = [
    {"pl": 1, "clip": "00001", "seconds": 20.0, "obj": 2},
    {"pl": 2, "clip": "00002", "seconds": 8.0, "obj": 3},
]
FIRST_PLAY_OBJ = 0     # 打开盘先跑这个对象：播正片
TOP_MENU_OBJ = 1       # 调菜单时跑这个对象：也播正片（测试盘没有交互菜单画面）


def u16(value: int) -> bytes:
    return struct.pack(">H", value)


def u32(value: int) -> bytes:
    return struct.pack(">I", value)


def pack_bits(fields):
    """把 (value, width) 依次拼成字节，最后一个字节高位补零。"""
    out = bytearray()
    acc = 0
    bits = 0
    for value, width in fields:
        acc = (acc << width) | (value & ((1 << width) - 1))
        bits += width
        while bits >= 8:
            bits -= 8
            out.append((acc >> bits) & 0xFF)
    if bits:
        out.append((acc << (8 - bits)) & 0xFF)
    return bytes(out)


def hdmv_command(playlist: int) -> bytes:
    """一条 HDMV 导航命令：BRANCH / PLAY / PlayPL <playlist>。

    字段顺序和 libbluray 的 mobj_parse_cmd() 一致：
    op_cnt(3) grp(2) sub_grp(3) | imm_op1(1) imm_op2(1) rsv(2) branch_opt(4)
    | rsv(4) cmp_opt(4) | rsv(3) set_opt(5) | dst(32) src(32)
    """
    head = pack_bits([
        (1, 3),            # op_cnt：一个操作数
        (0, 2),            # grp = BRANCH
        (2, 3),            # sub_grp = PLAY
        (1, 1),            # imm_op1：dst 是立即数
        (0, 1),            # imm_op2
        (0, 2),            # reserved
        (0, 4),            # branch_opt = PLAY_PL
        (0, 4),            # reserved
        (0, 4),            # cmp_opt
        (0, 3),            # reserved
        (0, 5),            # set_opt
    ])
    assert len(head) == 4, len(head)
    return head + u32(playlist) + u32(0)


def hdmv_obj(obj: int) -> bytes:
    """PlaybackObject 里的 HDMV 部分：8 字节（playback_type + object id）。"""
    return pack_bits([(0, 2), (0, 14)]) + u16(obj) + b"\0\0\0\0"


def playlist_obj(obj: int) -> bytes:
    """index.bdmv 的 first play / top menu：4 字节对象头 + 8 字节 HDMV 对象。

    object_type 的取值见 libbluray `index_data.h`：1 = HDMV、2 = BD-J。
    """
    return pack_bits([(1, 2)]) + b"\0\0\0" + hdmv_obj(obj)


def mpls(clip: str, seconds: float) -> bytes:
    """一条只有单个 PlayItem 的 mpls。

    结构（偏移都是字节）：
      0    "MPLS0200"
      8    PlayList 段起点
      12   PlayListMark 段起点
      16   扩展数据起点（0）
      20   20 字节保留
      40   AppInfo 长度（14）
      44   AppInfo 正文
      58   PlayList：长度、保留、PlayItem 数、SubPath 数，然后 PlayItem
    """
    # PlayItem：clip 名 + "M2TS" + 标志 + STC id + IN/OUT + UO + STN（空）
    play_item = bytearray()
    play_item += clip.encode("ascii")
    play_item += b"M2TS"
    play_item += u16(0x0001)          # 11 位保留 + 非多角度 + connection_condition=1
    play_item += bytes([0])           # STC_sequence_id
    play_item += u32(0)               # IN_time
    play_item += u32(int(seconds * 45000))   # OUT_time
    play_item += b"\0" * 8            # UO mask
    play_item += bytes([0])           # random_access_flag + 7 位保留
    play_item += bytes([0])           # still_mode
    play_item += u16(0)               # still_time
    # STN：长度 14、2 字节保留、8 个流计数、4 字节保留，没有流
    play_item += u16(14) + b"\0\0" + b"\0" * 8 + b"\0" * 4

    playlist = bytearray()
    playlist += u32(6 + 2 + len(play_item))   # 本段长度（不含这个长度字段）
    playlist += u16(0)                        # 保留
    playlist += u16(1)                        # PlayItem 数
    playlist += u16(0)                        # SubPath 数
    playlist += u16(len(play_item))           # PlayItem 长度（不含这个长度字段）
    playlist += play_item

    list_pos = 58
    mark_pos = list_pos + 4 + len(playlist)
    mark = u32(2) + u16(0)                    # 长度 + 0 条 mark

    data = bytearray()
    data += b"MPLS0200"
    data += u32(list_pos)
    data += u32(mark_pos)
    data += u32(0)                            # 扩展数据
    data += b"\0" * 20                        # 保留
    data += u32(14)                           # AppInfo 长度
    data += bytes([0, 1])                     # 保留 + playback_type=1（Movie）
    data += u16(0)                            # 保留
    data += b"\0" * 8                         # UO mask
    data += b"\0\0"                           # 标志位
    data += playlist
    data += mark
    return bytes(data)


def clpi(clip: str, seconds: float) -> bytes:
    """一条 clip 的 CLPI。

    mpv / libbluray 只用这里的两样东西：源包数（决定播放到哪结束）
    和 sequence 里的 STC 起点。EP map（CPI）留空即可，libbluray 会
    退化成「从头播到源包数」。
    """
    packets = (root / "BDMV/STREAM" / f"{clip}.m2ts").stat().st_size // 192

    seq_start = 190
    seq = u32(22) + bytes([0]) + bytes([1])       # 长度、保留、1 个 ATC sequence
    seq += u32(0)                                  # spn_atc_start
    seq += bytes([1, 0])                           # 1 个 STC sequence，offset 0
    seq += u16(0x1001)                             # PCR PID
    seq += u32(0)                                  # spn_stc_start
    seq += u32(0)                                  # presentation_start_time
    seq += u32(int(seconds * 45000))               # presentation_end_time
    assert len(seq) == 4 + 22, len(seq)

    prog_start = seq_start + len(seq)
    prog = u32(2) + bytes([0, 0])                  # 长度、保留、0 个 program

    cpi_start = prog_start + len(prog)
    cpi = u32(0)                                   # 空 EP map

    data = bytearray()
    data += b"HDMV0200"   # CLPI 的签名是 HDMV，不是 CLPI
    data += u32(seq_start)
    data += u32(prog_start)
    data += u32(cpi_start)
    data += u32(0)                                 # ClipMark
    data += u32(0)                                 # 扩展数据
    data += b"\0" * 12                             # 保留
    assert len(data) == 40, len(data)
    data += u32(146)                               # ClipInfo 长度
    data += u16(0)                                 # 保留
    data += bytes([1, 0])                          # clip_stream_type=1、application_type
    data += bytes([0]) * 4                         # 保留 + is_atc_delta=0
    data += u32(6_000_000)                         # ts_recording_rate
    data += u32(packets)                           # 源包数
    data += b"\0" * 128                            # 保留
    data += u16(0)                                 # TS type info 长度
    assert len(data) == seq_start, len(data)
    data += seq
    data += prog
    data += cpi
    return bytes(data)


def index_bdmv() -> bytes:
    index_start = 80
    table = bytearray()
    table += playlist_obj(FIRST_PLAY_OBJ)
    table += playlist_obj(TOP_MENU_OBJ)
    table += u16(len(TITLES))
    for title in TITLES:
        # object_type=1（HDMV）、access_type=0（可访问、不隐藏）、28 位保留
        table += pack_bits([(1, 2), (0, 2)]) + b"\0\0\0"
        table += hdmv_obj(title["obj"])

    data = bytearray()
    data += b"INDX0200"
    data += u32(index_start)
    data += u32(0)                                 # 扩展数据
    data += b"\0" * 24                             # 到 AppInfo 之前
    data += u32(34)                                # AppInfo 长度
    data += bytes([0, 0])                          # 保留 + 各种初始化标志
    data += b"\0" * 32                             # provider user data
    data += b"\0" * (index_start - len(data))
    data += u32(len(table)) + table                # 索引段长度 + 内容
    return bytes(data)


def movieobject_bdmv() -> bytes:
    objects = [
        hdmv_command(TITLES[0]["pl"]),   # first play：播正片
        hdmv_command(TITLES[0]["pl"]),   # top menu：也播正片
    ]
    objects += [hdmv_command(t["pl"]) for t in TITLES]

    body = bytearray()
    for cmds in objects:
        # 1 位 resume、1 位 menu_call、1 位 title_search、13 位保留
        body += pack_bits([(0, 1), (1, 1), (1, 1), (0, 13)])
        body += u16(1)                # 一条命令
        body += cmds
    assert all(len(c) == 12 for c in objects)

    data = bytearray()
    data += b"MOBJ0200"
    data += u32(0)                    # 扩展数据
    data += b"\0" * 28                # 到数据段之前
    data += u32(6 + len(body))        # 数据段长度
    data += u32(0)                    # 保留
    data += u16(len(objects))
    data += body
    return bytes(data)


for title in TITLES:
    root.joinpath(f"BDMV/PLAYLIST/{title['pl']:05d}.mpls").write_bytes(
        mpls(title["clip"], title["seconds"]))
    root.joinpath(f"BDMV/CLIPINF/{title['clip']}.clpi").write_bytes(
        clpi(title["clip"], title["seconds"]))

root.joinpath("BDMV/index.bdmv").write_bytes(index_bdmv())
root.joinpath("BDMV/MovieObject.bdmv").write_bytes(movieobject_bdmv())
root.joinpath("BDMV/META/DL/bdmt_eng.xml").write_text(
    '<?xml version="1.0" encoding="UTF-8"?>'
    "<disclib><di:discinfo><di:title><di:name>Test Disc</di:name>"
    "</di:title></di:discinfo></disclib>",
    encoding="utf-8",
)
PY

# 必须带 UDF：蓝光（libbluray）只认 UDF，纯 ISO9660 的镜像读不出
# VIDEO_TS / BDMV，会报 `udfread ERROR: ECMA 167 Volume Recognition failed`。
hdiutil makehybrid -quiet -o "$ISO" "$WORK" -udf -iso -joliet
echo "$ISO"
