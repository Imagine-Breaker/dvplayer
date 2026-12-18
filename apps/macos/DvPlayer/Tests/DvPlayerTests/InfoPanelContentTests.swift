import DvCore
import Foundation
import XCTest
@testable import DvPlayer

/// 「媒体信息」面板的区块内容（本地播放没有服务端 source / 媒体信息；
/// 在线播放服务端字段可能缺失）：
/// 1. 视频区块逐字段回退——服务端有值用服务端的，缺的字段回退 mpv 探测参数
///    （与底部规格条同口径）；服务端与探测一无所有时跳过区块（占位行兜底）；
/// 2. 音频 / 字幕区块整块回退读内核轨表，选中轨打勾；
/// 3. 三区块全空时的占位文案：加载中 = 内核探测中，起播后 = 源未提供。
final class InfoPanelContentTests: XCTestCase {

    // MARK: - 测试用模型构造（模型都是 Codable，memberwise init 跨模块不可见）

    /// 元组数组逐行断言不便，统一拍成「键=值」字符串比较。
    private func flat(_ lines: [(String, String)]?) -> [String] {
        lines?.map { "\($0.0)=\($0.1)" } ?? []
    }

    private func makeSource(videoCodec: String? = nil, resolution: String? = nil,
                            colorRange: String? = nil) -> PlaySource {
        var parts = [#" "itemId": "i", "title": "t", "url": "u", "headers": [], "#
                      + #""isDirect": true, "disc": false, "mediaGuid": "", "#
                      + #""positionSeconds": 0, "durationSeconds": 0, "#
                      + #""dolbyVision": false"#]
        if let videoCodec { parts.append(#""videoCodec": "\#(videoCodec)""#) }
        if let resolution { parts.append(#""resolution": "\#(resolution)""#) }
        if let colorRange { parts.append(#""colorRange": "\#(colorRange)""#) }
        let json = "{" + parts.joined(separator: ", ") + "}"
        return try! JSONDecoder().decode(PlaySource.self, from: Data(json.utf8))
    }

    private func makeVideo(codec: String? = nil, width: Int? = nil, height: Int? = nil,
                           fps: Double? = nil, bitRate: Int64? = nil,
                           colorRange: String? = nil) -> VideoInfo {
        var parts: [String] = []
        if let codec { parts.append(#""codec": "\#(codec)""#) }
        if let width { parts.append(#""width": \#(width)"#) }
        if let height { parts.append(#""height": \#(height)"#) }
        if let fps { parts.append(#""frameRate": \#(fps)"#) }
        if let bitRate { parts.append(#""bitRate": \#(bitRate)"#) }
        if let colorRange { parts.append(#""colorRange": "\#(colorRange)""#) }
        let json = "{" + parts.joined(separator: ", ") + "}"
        return try! JSONDecoder().decode(VideoInfo.self, from: Data(json.utf8))
    }

    // MARK: - 视频区块：服务端优先

    func testVideoLinesServerCompleteIgnoresProbe() {
        // 在线正常路径：服务端字段齐全，探测值再全也不参与。
        let source = makeSource(videoCodec: "hevc", resolution: "2160p", colorRange: "HDR")
        let video = makeVideo(codec: "h265", width: 3840, height: 2160,
                              fps: 24, bitRate: 40_000_000, colorRange: "HDR")
        let lines = InfoPanelContent.videoLines(video: video, source: source,
                                                codec: "mpeg4", width: 640, height: 360,
                                                fps: 15, bitrate: 300_000, range: "SDR")
        XCTAssertEqual(flat(lines), ["编码=h265", "分辨率=4K", "动态范围=HDR",
                                     "帧率=24 FPS", "码率=40.0 Mbps"])
    }

    func testVideoLinesServerPartialFillsMissingFromProbe() {
        // 逐字段回退的核心场景：source 在、个别字段缺 → 缺的字段吃探测值，
        // 服务端给了的字段保持服务端的。
        let source = makeSource(videoCodec: "h264")
        let lines = InfoPanelContent.videoLines(video: nil, source: source,
                                                codec: "hevc", width: 1920, height: 1080,
                                                fps: 25, bitrate: 4_400_000, range: "SDR")
        XCTAssertEqual(flat(lines), ["编码=h264", "分辨率=1080p", "动态范围=SDR",
                                     "帧率=25 FPS", "码率=4.4 Mbps"])
    }

    // MARK: - 视频区块：服务端字段全缺场景（source 在）

    func testVideoLinesSourcePresentProbeFallback() {
        // 服务端 source 在但 codec / 分辨率 / colorRange 全 nil、mediaInfo 无 video：
        // 视频区块整块回退探测参数，与规格条同口径（H264 / 1080p / 25FPS / 4.4mbps）。
        let source = makeSource()
        let lines = InfoPanelContent.videoLines(video: nil, source: source,
                                                codec: "h264", width: 1920, height: 1080,
                                                fps: 25, bitrate: 4_400_000, range: "SDR")
        XCTAssertEqual(flat(lines), ["编码=H264", "分辨率=1080p", "动态范围=SDR",
                                     "帧率=25 FPS", "码率=4.4 Mbps"])
    }

    func testVideoLinesLocalProbeFallback() {
        // source 整体 nil（本地播放）：探测参数全量回退，编码大写、分辨率分档。
        let lines = InfoPanelContent.videoLines(video: nil, source: nil,
                                                codec: "mpeg4", width: 1280, height: 720,
                                                fps: 15, bitrate: 500_000, range: "SDR")
        XCTAssertEqual(flat(lines), ["编码=MPEG4", "分辨率=720p", "动态范围=SDR",
                                     "帧率=15 FPS", "码率=0.5 Mbps"])
    }

    func testVideoLinesServerResolutionLabelBeatsProbe() {
        // 服务端给 resolutionLabel（4K）时优先于探测的 2160p 分档口径。
        let source = makeSource()
        let video = makeVideo(width: 3840, height: 2160)
        let lines = InfoPanelContent.videoLines(video: video, source: source,
                                                codec: "h264", width: 1280, height: 720,
                                                fps: 0, bitrate: 0, range: nil)
        XCTAssertEqual(flat(lines), ["编码=H264", "分辨率=4K", "动态范围=SDR"])
    }

    // MARK: - 视频区块：空数据边界

    func testVideoLinesNilWhenNothingAtAll() {
        // 服务端与探测一无所有：nil，面板跳过该区块（全空时占位行兜底）。
        XCTAssertNil(InfoPanelContent.videoLines(video: nil, source: nil,
                                                 codec: "", width: 0, height: 0,
                                                 fps: 0, bitrate: 0, range: nil))
    }

    func testVideoLinesSourcePresentProbeEmptyKeepsDashes() {
        // source 在、字段全缺、探测也没到：保持「--」行（与修复前在线行为一致），
        // 探测到了才会被填上。
        let source = makeSource()
        let lines = InfoPanelContent.videoLines(video: nil, source: source,
                                                codec: "", width: 0, height: 0,
                                                fps: 0, bitrate: 0, range: nil)
        XCTAssertEqual(flat(lines), ["编码=--", "分辨率=--", "动态范围=SDR"])
    }

    func testVideoLinesFpsAndBitrateOmittedWithoutValue() {
        // 帧率 / 码率两边都没有值：不编造行。
        let lines = InfoPanelContent.videoLines(video: nil, source: makeSource(),
                                                codec: "h264", width: 1920, height: 1080,
                                                fps: 0, bitrate: 0, range: nil)
        XCTAssertEqual(flat(lines), ["编码=H264", "分辨率=1080p", "动态范围=SDR"])
    }

    // MARK: - 视频区块：动态范围取值顺序

    func testVideoLinesDynamicRangeOrder() {
        // 服务端 colorRange > source colorRange > 探测 range > 默认 SDR。
        let withServer = InfoPanelContent.videoLines(
            video: makeVideo(colorRange: "HDR"), source: makeSource(colorRange: "HLG"),
            codec: "", width: 0, height: 0, fps: 0, bitrate: 0, range: "SDR")
        XCTAssertEqual(flat(withServer), ["编码=--", "分辨率=--", "动态范围=HDR"])

        let withSource = InfoPanelContent.videoLines(
            video: nil, source: makeSource(colorRange: "HLG"),
            codec: "", width: 0, height: 0, fps: 0, bitrate: 0, range: "SDR")
        XCTAssertEqual(flat(withSource), ["编码=--", "分辨率=--", "动态范围=HLG"])

        let withProbe = InfoPanelContent.videoLines(
            video: nil, source: makeSource(),
            codec: "", width: 0, height: 0, fps: 0, bitrate: 0, range: "HDR10")
        XCTAssertEqual(flat(withProbe), ["编码=--", "分辨率=--", "动态范围=HDR10"])
    }

    func testResolutionLabelBuckets() {
        XCTAssertEqual(InfoPanelContent.resolutionLabel(width: 3840, height: 2160), "4K")
        XCTAssertEqual(InfoPanelContent.resolutionLabel(width: 2560, height: 1440), "1440p")
        XCTAssertEqual(InfoPanelContent.resolutionLabel(width: 1920, height: 1080), "1080p")
        XCTAssertEqual(InfoPanelContent.resolutionLabel(width: 1280, height: 720), "720p")
        // 1200 宽以下不分档：给精确像素。
        XCTAssertEqual(InfoPanelContent.resolutionLabel(width: 640, height: 360), "640x360")
    }

    // MARK: - 音频 / 字幕回退（内核轨表）

    private func track(_ id: Int64, _ name: String, _ detail: String) -> PlayerTrack {
        PlayerTrack(id: id, name: name, detail: detail,
                    language: nil, title: nil, isDefault: false)
    }

    func testKernelTrackLinesMarksSelected() {
        let tracks = [track(1, "音轨 1", "中文 · aac"), track(2, "音轨 2", "英语")]
        let lines = InfoPanelContent.kernelTrackLines(tracks: tracks, selectedId: 2)
        XCTAssertEqual(flat(lines), ["音轨 1=中文 · aac", "音轨 2=✓ 英语"])
    }

    func testKernelTrackLinesNoSelectionKeepsPlainDetail() {
        // selectedId 不在轨表里（比如还没选轨）：谁都不打勾。
        let tracks = [track(1, "关闭字幕", "")]
        let lines = InfoPanelContent.kernelTrackLines(tracks: tracks, selectedId: 0)
        XCTAssertEqual(flat(lines), ["关闭字幕=--"])
    }

    func testKernelTrackLinesEmptyTracks() {
        XCTAssertEqual(flat(InfoPanelContent.kernelTrackLines(tracks: [], selectedId: 0)), [])
    }

    // MARK: - 占位文案

    func testPlaceholderText() {
        XCTAssertEqual(InfoPanelContent.placeholderText(loading: true), "内核探测中…")
        XCTAssertEqual(InfoPanelContent.placeholderText(loading: false), "源未提供媒体信息")
    }
}