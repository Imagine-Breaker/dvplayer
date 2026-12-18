import DvCore

/// 播放页「媒体信息」面板三区块的回退内容。
///
/// 本地播放（以及在线取媒体信息失败）的会话里没有服务端 source / mediaInfo，
/// 面板三区块过去对缺数据整体静默跳过，只剩标题栏。这里用会话里现成的数据
/// 拼回退行——零新增请求，只动渲染回退，不动取数：
/// - 视频：mpv 回报的画面参数（与底部规格条同源同口径）；
/// - 音频 / 字幕：内核轨表（track-list）；
/// - 三区块全空时面板画一行占位（见 `placeholderText`），不再整块空白。
///
/// 纯函数，不依赖 PlayerSession，方便单测。
enum InfoPanelContent {

    /// 视频区块行：编码 / 分辨率 / 动态范围 / 帧率 / 码率逐字段取值——服务端
    /// （mediaInfo.video / source）有值就用服务端的，缺的字段回退 mpv 探测参数
    /// （与底部规格条同口径），探测也没有才给「--」或省略该行。source 整体为
    /// nil（本地播放）时同样适用。服务端与探测一无所有时返回 nil——面板先跳过
    /// 该区块，三区块全空时由占位行兜底。
    static func videoLines(video: VideoInfo?, source: PlaySource?,
                           codec: String, width: Int, height: Int,
                           fps: Double, bitrate: Double,
                           range: String?) -> [(String, String)]? {
        guard video != nil || source != nil
                || !codec.isEmpty || width > 0 || height > 0 || fps > 0 || bitrate > 0 else {
            return nil
        }
        var lines: [(String, String)] = []
        let probeCodec = codec.isEmpty ? nil : codec.uppercased()
        lines.append(("编码", video?.codec ?? source?.videoCodec ?? probeCodec ?? "--"))
        let serverSize: String? = {
            guard let w = video?.width, let h = video?.height, w > 0, h > 0 else { return nil }
            return "\(w)x\(h)"
        }()
        let probeSize: String? = (width > 0 && height > 0)
            ? resolutionLabel(width: width, height: height) : nil
        lines.append(("分辨率", video?.resolutionLabel ?? source?.resolution
                      ?? serverSize ?? probeSize ?? "--"))
        lines.append(("动态范围", video?.colorRange ?? source?.colorRange ?? range ?? "SDR"))
        if source?.dolbyVision == true || video?.dolbyVision == true {
            lines.append(("杜比视界", "是"))
        }
        if let fps = video?.frameRate, fps > 0 {
            lines.append(("帧率", "\(Int(fps.rounded())) FPS"))
        } else if fps > 0 {
            lines.append(("帧率", "\(Int(fps.rounded())) FPS"))
        }
        if let rate = video?.bitRate, rate > 0 {
            lines.append(("码率", String(format: "%.1f Mbps", Double(rate) / 1_000_000)))
        } else if bitrate > 0 {
            lines.append(("码率", String(format: "%.1f Mbps", bitrate / 1_000_000)))
        }
        if let title = video?.title, !title.isEmpty {
            lines.append(("标题", title))
        }
        return lines
    }

    /// 音频 / 字幕区块的回退行：内核轨表。与服务端信息行同形——
    /// 左边名字、右边详情，当前选中轨打勾；详情缺失给「--」。
    static func kernelTrackLines(tracks: [PlayerTrack], selectedId: Int64) -> [(String, String)] {
        tracks.map { track in
            let detail = track.detail.isEmpty ? "--" : track.detail
            return (track.name, (track.id == selectedId ? "✓ " : "") + detail)
        }
    }

    /// 分辨率标签，与 `VideoInfo.resolutionLabel` / 底部规格条同口径：按宽分档。
    static func resolutionLabel(width: Int, height: Int) -> String {
        if width >= 3600 { return "4K" }
        if width >= 2500 { return "1440p" }
        if width >= 1800 { return "1080p" }
        if width >= 1200 { return "720p" }
        return "\(width)x\(height)"
    }

    /// 三区块全空时的占位文案：还在加载 = 内核探测中；
    /// 起播之后仍然一无所获 = 源确实没给。
    static func placeholderText(loading: Bool) -> String {
        loading ? "内核探测中…" : "源未提供媒体信息"
    }
}