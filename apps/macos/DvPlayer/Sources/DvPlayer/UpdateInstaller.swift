import AppKit
import Combine
import CryptoKit
import Foundation

/// 应用内更新：下载当前架构的 zip → 校验 SHA-256 / 签名 → 原子替换当前
/// `.app` → 重启。
///
/// 只替换 `Bundle.main.bundleURL` 这个包：发布版在 `/Applications` 里可直接
/// 覆盖；开发构建（不是 `.app`）会退回「自己下载」，不去猜用户的工作区。
@MainActor
final class UpdateInstaller: ObservableObject {
    enum Phase: Equatable {
        case idle
        case downloading
        case installing
        case done
        case failed(String)
    }

    static let shared = UpdateInstaller()

    @Published private(set) var phase: Phase = .idle
    /// 正在处理的版本，界面用来避免把旧状态画到新弹窗上。
    @Published private(set) var version: String?

    private init() {}

    func reset() {
        phase = .idle
        version = nil
    }

    func install(_ update: AvailableUpdate, proxy: String?) async {
        switch phase {
        case .downloading, .installing:
            return
        default:
            break
        }

        version = update.version

        // 开发构建换不了自己的包：先判断，别让用户白等一个完整下载。
        let target = Bundle.main.bundleURL
        guard target.pathExtension.lowercased() == "app" else {
            phase = .failed("当前是开发构建，不能自动替换；请点「自己下载」。")
            return
        }
        guard let asset = update.asset else {
            phase = .failed("这个版本没有附安装包，请点「自己下载」。")
            return
        }

        phase = .downloading
        let fm = FileManager.default
        let zip = fm.temporaryDirectory
            .appendingPathComponent("DvPlayerUpdate-\(UUID().uuidString).zip")

        do {
            let url = UpdateProxy.apply(asset.url, proxy: proxy)
            NSLog("[Update] download \(url.absoluteString)")
            let (downloaded, response) = try await URLSession.shared.download(from: url)
            if let http = response as? HTTPURLResponse, http.statusCode != 200 {
                throw UpdateError.download("服务器返回 HTTP \(http.statusCode)")
            }
            try Task.checkCancellation()

            // `URLSession` 的临时文件没有扩展名，先挪到带 `.zip` 的路径再解压。
            try? fm.removeItem(at: zip)
            try fm.moveItem(at: downloaded, to: zip)
            defer { try? fm.removeItem(at: zip) }
            NSLog("[Update] downloaded \(zip.path)")

            // 摘要来自直连的 GitHub API：代理即使换了包，这里也过不去。
            try Self.verify(zip, asset: asset)

            phase = .installing
            // ditto / codesign 会阻塞当前线程：放到后台，让「正在安装」画得出来。
            try await Task.detached(priority: .userInitiated) {
                try Self.installZip(zip, over: target)
            }.value

            phase = .done
            NSLog("[Update] installed into \(target.path)")

            // 旧 bundle 已经被换掉，别在原地多停留：立刻交给等待脚本拉起新包。
            relaunch(target)
        } catch {
            NSLog("[Update] failed: \(error.localizedDescription)")
            phase = .failed(error.localizedDescription)
        }
    }

    // MARK: - 后台步骤

    private nonisolated static func verify(_ zip: URL, asset: UpdateAsset) throws {
        if let expected = asset.size {
            let size = (try? FileManager.default
                .attributesOfItem(atPath: zip.path)[.size] as? NSNumber)?.int64Value
            guard size == expected else {
                throw UpdateError.download("安装包大小不对（\(size ?? -1) ≠ \(expected)）")
            }
        }

        let hash = try sha256(of: zip)
        guard hash.caseInsensitiveCompare(asset.sha256) == .orderedSame else {
            throw UpdateError.download("安装包校验失败（SHA-256 不一致）")
        }
    }

    private nonisolated static func sha256(of url: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }

        var hasher = SHA256()
        while let chunk = try handle.read(upToCount: 1 << 20), !chunk.isEmpty {
            hasher.update(data: chunk)
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    private nonisolated static func installZip(_ zip: URL, over target: URL) throws {
        let fm = FileManager.default
        let parent = target.deletingLastPathComponent()
        guard fm.isWritableFile(atPath: parent.path) else {
            throw UpdateError.install("没有写入 \(parent.path) 的权限；请点「自己下载」。")
        }

        // 解压到目标同卷的临时目录：最后一步可以原子换位，失败还留旧包。
        let staging = parent.appendingPathComponent(
            ".DvPlayerUpdate-\(UUID().uuidString)", isDirectory: true)
        try fm.createDirectory(at: staging, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: staging) }

        try run("/usr/bin/ditto", ["-x", "-k", zip.path, staging.path])
        guard let app = findApp(in: staging) else {
            throw UpdateError.install("安装包里没有找到 DV Player.app")
        }

        // 包里必须是同一个应用，签名也得完整：防止代理返回错误页面 / 半截包。
        if let identifier = Bundle.main.bundleIdentifier,
           Bundle(url: app)?.bundleIdentifier != identifier {
            throw UpdateError.install("安装包不是 DV Player，已取消。")
        }
        try run("/usr/bin/codesign", ["--verify", "--deep", "--strict", app.path])
        // 下载来的包带 quarantine，不去掉的话下次启动会被 Gatekeeper 拦。
        try? run("/usr/bin/xattr", ["-dr", "com.apple.quarantine", app.path])

        // 同卷原子替换：旧包要么完整保留，要么完整换成新包，不会半残。
        _ = try fm.replaceItemAt(target, withItemAt: app,
                                 backupItemName: nil,
                                 options: .usingNewMetadataOnly)
    }

    private nonisolated static func findApp(in root: URL) -> URL? {
        guard let enumerator = FileManager.default.enumerator(
            at: root, includingPropertiesForKeys: [.isDirectoryKey]) else {
            return nil
        }
        for case let url as URL in enumerator
        where url.pathExtension.lowercased() == "app" {
            return url
        }
        return nil
    }

    /// 先等本进程真正退出，再由脱离的 shell 拉起新包，避免两个实例同时跑。
    private func relaunch(_ target: URL) {
        let pid = ProcessInfo.processInfo.processIdentifier
        let path = target.path.replacingOccurrences(of: "'", with: "'\\''")
        let script = "while kill -0 \(pid) 2>/dev/null; do sleep 0.2; done; "
            + "/usr/bin/open -n '\(path)'"

        let process = Process()
        process.executableURL = URL(fileURLWithPath: "/bin/sh")
        process.arguments = ["-c", script]
        process.standardOutput = FileHandle.nullDevice
        process.standardError = FileHandle.nullDevice
        try? process.run()
        NSApp.terminate(nil)
    }

    private nonisolated static func run(_ path: String, _ arguments: [String]) throws {
        let process = Process()
        process.executableURL = URL(fileURLWithPath: path)
        process.arguments = arguments
        try process.run()
        process.waitUntilExit()
        guard process.terminationStatus == 0 else {
            throw UpdateError.install(
                "\(URL(fileURLWithPath: path).lastPathComponent) 失败（\(process.terminationStatus)）")
        }
    }
}

private enum UpdateError: LocalizedError {
    case download(String)
    case install(String)

    var errorDescription: String? {
        switch self {
        case .download(let message): return "下载失败：\(message)"
        case .install(let message): return "安装失败：\(message)"
        }
    }
}
