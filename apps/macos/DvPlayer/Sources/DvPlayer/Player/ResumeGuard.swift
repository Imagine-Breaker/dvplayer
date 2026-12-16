import Foundation

/// 起播点裁决与进度上报保护（纯逻辑，可单测；与 Windows 的 `PlaybackStart` 同构）。
///
/// 1. 显式起播点优先：「继续观看」类显式续播入口（底条 / Hero / 右键「播放」/
///    观看记录页底条）把记录里的位置作为显式起播点传下来，**不受**
///    「从上次位置继续」开关门控——那个开关只约束「从媒体库 / 详情点开时
///    要不要按服务端续播点自动续播」这条兜底链；
/// 2. 片尾守卫对所有起播点生效：起点落在片尾（>= 时长 - 1 秒）就从头放，
///    防 mpv 一加载就 EOF；显式续播点同样适用，与 Android 同意图；
/// 3. 进度上报只增不减：服务端续播点取「起播那一刻的位置」与「本次会话
///    上报过的最大位置」里较晚的一个（`PlaybackReportFloor`），从头看 /
///    回退后关窗不会把更大的已有续播点洗成小位置（丢失不可逆）。
///    「移除记录 / 标记未看」等显式重置走各自的核心接口，不受此约束。
enum ResumeGuard {
    /// 续播点小于这个秒数就从头发（片头通常几十秒）；与 Windows 同值。
    static let thresholdSeconds: Double = 5

    /// 裁决起播点。`startSeconds` 非 nil 时以它为准（详情页「重头看」传 0，
    /// 显式续播入口传记录位置），否则按「从上次位置继续」开关 + 阈值取
    /// 服务端续播点。
    static func resolveStart(serverPositionSeconds: Int,
                             durationSeconds: Int,
                             startSeconds: Double?,
                             resumeEnabled: Bool) -> Double {
        var start = startSeconds
            ?? (resumeEnabled && Double(serverPositionSeconds) >= thresholdSeconds
                ? Double(serverPositionSeconds)
                : 0)

        // 片尾守卫：起点落在片尾就从头放。显式续播点也适用——记录停在片尾
        // 的条目照播会一加载就 EOF。「重头看」的 0 不受影响（0 从头放）。
        if start > 0, durationSeconds > 0, start >= Double(durationSeconds) - 1 {
            start = 0
        }

        return start
    }
}

/// 进度上报地板：服务端续播点只增不减（取较晚者）。
/// 每个条目起播 / 切集时重置为起播那一刻的服务端位置；会话内地板只随上报
/// 位置前进，从头看、回退后关窗都不会把更大的已有续播点写小。
struct PlaybackReportFloor {
    private var floor: Double = 0

    /// 新条目起播 / 切集时调用：地板重置为起播那一刻的服务端位置。
    mutating func reset(serverPositionSeconds: Int) {
        floor = Double(max(0, serverPositionSeconds))
    }

    /// 夹取要上报的位置：低于地板就报地板本身（等于不写回退值），
    /// 同时让地板前进，保证会话内单调不减。
    mutating func clamp(_ position: Double) -> Double {
        floor = max(floor, position)
        return floor
    }
}