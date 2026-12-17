import Foundation
import DvCore

/// 首页落盘快照里的一行：某个库的第一页条目（12 条，和首页行一致）。
struct CachedHomeSection: Codable, Sendable {
    var libraryId: String
    var items: [MediaItem]
    var total: Int
}

/// 首页快照：库列表 + 观看记录 + 收藏 + 各库第一页。
///
/// 只存首页要用的四样；播放进度、搜索、详情这些不进这里。
/// 启动时先拿它把首页铺出来，连接和刷新在后台照跑，回来替换成新鲜数据。
struct HomeSnapshot: Codable, Sendable {
    /// 结构版本：以后改字段就 +1，旧版本文件一律当没有缓存。
    var version = 1
    var savedAt = Date()
    var libraries: [MediaLibrary] = []
    var records: [PlayRecord] = []
    var favorites: [MediaItem] = []
    var sections: [CachedHomeSection] = []
}

/// 首页数据落盘：让下次启动「先见首页、后见网络」。
///
/// 读的一侧永远看不到写了一半的文件（`.atomic` 写临时文件再改名）；
/// 损坏 / 版本不对一律当没有缓存，绝不让首页起不来。
enum HomeDiskCache {

    static func defaultFileURL(directory: URL = AppSettings.directory) -> URL {
        directory.appendingPathComponent("home-snapshot.json")
    }

    /// 读快照；没有 / 损坏 / 版本不对都返回 nil。
    static func load(from url: URL) -> HomeSnapshot? {
        guard let data = try? Data(contentsOf: url) else { return nil }
        guard let snapshot = try? JSONDecoder().decode(HomeSnapshot.self, from: data) else {
            return nil
        }
        guard snapshot.version == 1 else { return nil }
        return snapshot
    }

    /// 写快照：原子替换，写失败不影响界面（缓存而已）。
    static func save(_ snapshot: HomeSnapshot, to url: URL) {
        guard let data = try? JSONEncoder().encode(snapshot) else { return }
        try? FileManager.default.createDirectory(at: url.deletingLastPathComponent(),
                                                 withIntermediateDirectories: true)
        try? data.write(to: url, options: .atomic)
    }

    /// 把这次真读回来的部分并进快照。`nil` = 这一段这次没读成功，
    /// 保留快照里的旧值（下次启动还能先铺出来）；非 nil（包括空数组）
    /// 就覆盖——「真的没有记录」也要如实落盘，不能一直留着陈旧的。
    static func merging(_ snapshot: HomeSnapshot,
                        libraries: [MediaLibrary]?,
                        records: [PlayRecord]?,
                        favorites: [MediaItem]?,
                        sections: [CachedHomeSection]?) -> HomeSnapshot {
        var merged = snapshot
        if let libraries { merged.libraries = libraries }
        if let records { merged.records = records }
        if let favorites { merged.favorites = favorites }
        if let sections { merged.sections = sections }
        merged.savedAt = Date()
        return merged
    }

    /// sections 按 libraryId 合并：新到的覆盖同 id 的旧行，这一轮没出现的
    /// 保留（单源范围只铺了这一个源的行，不能把其它源的缓存顶掉）；
    /// `liveIds` 非空时把已不在库列表里的旧行清掉（库删了就不再攒着）。
    static func mergedSections(_ existing: [CachedHomeSection],
                               incoming: [LibrarySection],
                               liveIds: Set<String>) -> [CachedHomeSection] {
        var byId = Dictionary(existing.map { ($0.libraryId, $0) },
                              uniquingKeysWith: { first, _ in first })
        for section in incoming {
            byId[section.library.id] = CachedHomeSection(libraryId: section.library.id,
                                                          items: section.items,
                                                          total: section.total)
        }
        return byId
            .filter { liveIds.isEmpty || liveIds.contains($0.key) }
            .sorted { $0.key < $1.key }
            .map(\.value)
    }
}
