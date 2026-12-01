import Foundation
import SwiftUI
import DvCore

/// 一个媒体库的首页数据：库本身 + 第一页条目（用来铺横向行）。
struct LibrarySection: Identifiable {
    let library: MediaLibrary
    var items: [MediaItem]
    /// 库里条目总数（分页接口给的 total），标题右侧显示，和 Windows 的「数量 ›」一致。
    var total: Int
    var id: String { library.id }
}

/// 页面内要打开的网格：库用 items，季 / 剧 / 目录用 children。
struct BrowseTarget {
    let id: String
    let title: String
    let isLibrary: Bool
}

/// 聚焦横幅（v2「今日主推」）的一条。
struct HeroItem: Identifiable {
    let id: String
    let title: String
    let meta: String
    let overview: String?
    let chips: [String]
    let backdrop: String?
    let poster: String?
    let kind: String
    let sourceId: String
    let sourceName: String
    /// 只用于排序（有横版图 > 评分高），界面上不显示。
    var rating: Double = 0
    /// 未看完的记录（不在「继续观看」行里的那些旧进度）：主按钮变「继续观看 · 第 N 集」。
    var resume: PlayRecord?
}

/// 首页（docs/UI-DESIGN.md §6.3）：继续观看（当前源范围，「全部源」才跨源）→ 聚焦横幅 → 每库一行。
/// 源范围由 `AppState.scope` 决定：「全部源」跨源聚合，选中单源只看该源；
/// 卡片进详情 / 库网格都在这个页面里换路由，和 Windows 一样不另开窗口。
struct LibrariesPage: View {
    @EnvironmentObject private var state: AppState

    @State private var sections: [LibrarySection] = []
    @State private var heroes: [HeroItem] = []
    @State private var heroIndex = 0
    @State private var loading = true
    @State private var browseTarget: BrowseTarget?
    @State private var detailId: String?
    /// 详情关掉后 +1：让库网格重拉已加载页（进度 / 收藏会变），筛选和滚动不动。
    @State private var browseRefresh = 0
    /// 截图巡检：`DVPLAYER_HERO_HOVER=1` 强制显示横幅左右箭头（平时只在悬停时出现）。
    @State private var heroHovering =
        ProcessInfo.processInfo.environment["DVPLAYER_HERO_HOVER"] == "1"
    /// 这份页面状态属于哪个范围：切源时要把详情 / 网格清掉。
    @State private var loadedScopeKey: String?
    /// 上次加载时的连接代号：重连后库数据要重新拉。
    @State private var loadedGeneration = -1
    /// 顶栏刷新按钮的代号：变了就换随机盐重排今日主推。
    @State private var loadedRefreshSerial = 0
    @State private var refreshSalt = ""
    /// Hero 详情补齐任务：换源 / 重新加载时取消上一个。
    @State private var heroUpgradeTask: Task<Void, Never>?

    // MARK: - 当前范围

    private var isAll: Bool { state.isAllScope }

    /// 继续观看：源范围只显示当前源的记录（选了「飞牛影视」还混进 SMB 的记录
    /// 很怪，用户反馈）；「全部源」时才跨源聚合（§6.3，与 Windows 一致）。
    private var continueRecords: [PlayRecord] {
        state.records
            .filter { isAll || $0.sourceId == state.scope }
            .filter { $0.durationSeconds <= 0 || Double($0.positionSeconds) < Double($0.durationSeconds) * 0.98 }
            .sorted { ($0.lastPlayed ?? 0) > ($1.lastPlayed ?? 0) }
            .prefix(20)
            .map { $0 }
    }

    private var currentHero: HeroItem? {
        heroes.indices.contains(heroIndex) ? heroes[heroIndex] : heroes.first
    }

    /// 导航栏玻璃「透出 Hero」读的那张图（§6.6）：横幅当前帧的横版图 / 海报。
    private var currentArt: String? {
        guard let hero = currentHero else { return nil }
        return hero.backdrop ?? hero.poster
    }

    var body: some View {
        ZStack {
            if let target = browseTarget {
                BrowseView(scopeId: target.id, title: target.title,
                           isLibrary: target.isLibrary,
                           refreshToken: browseRefresh,
                           onBack: { self.browseTarget = nil },
                           onOpen: { self.detailId = $0 })
                    .transition(.opacity)
            } else {
                home
                    .transition(.opacity)
            }

            // 详情**叠在**列表上面，不要替掉它：换成 if/else 分支会把 BrowseView
            // 从视图树里摘掉，@State 跟着销毁，返回后分类、排序、分页和滚动位置
            // 全回到默认值（选了「电影」再点进详情，回来又变成「全部」）。
            if let detailId {
                DetailPage(itemId: detailId, onBack: {
                    self.detailId = nil
                    self.browseRefresh &+= 1
                })
                .transition(.opacity)
                .zIndex(1)
            }
        }
        // 库列表是 refresh() 里后到的：核心就绪那一刻它可能还是空的。
        // 只按 core 是否为空重载，会先画出一个空首页，之后 libraries 到了也不再拉。
        .task(id: "\(state.scope)|\(state.core == nil)|\(state.libraries.count)|\(state.homeRefreshSerial)") {
            await load()
        }
        .task(id: heroes.count) { await rotateHero() }
        .onAppear {
            state.railArtwork = currentArt
            AmbientTint.apply(currentArt, to: $state.heroTint)
        }
        .onChange(of: currentArt) { art in
            state.railArtwork = art
            AmbientTint.apply(art, to: $state.heroTint)
        }
        .onDisappear {
            state.railArtwork = nil
            AmbientTint.apply(nil, to: $state.heroTint)
        }
    }

    // MARK: - 首页骨架

    private var home: some View {
        GeometryReader { geo in
            PageScroll {
                LazyVStack(alignment: .leading, spacing: Theme.sectionGap) {
                    if !heroes.isEmpty, let hero = currentHero {
                        heroBanner(hero, height: heroHeight(geo.size.height))
                    }

                    if !continueRecords.isEmpty {
                        continueBlock
                    }

                    ForEach(sections) { section in
                        sectionBlock(section)
                    }

                    if continueRecords.isEmpty, heroes.isEmpty, sections.isEmpty {
                        emptyArea
                            .padding(.top, 24)
                    }
                }
                .padding(.leading, state.contentLeading)
                .padding(.trailing, Theme.pageMargin)
                .padding(.top, 12)
                .padding(.bottom, 48)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .overlay(alignment: .center) {
                if loading && sections.isEmpty {
                    ProgressView().controlSize(.large)
                } else if sections.isEmpty, let hint = emptyHint {
                    VStack(spacing: 10) {
                        if hint.spinner {
                            ProgressView().controlSize(.small)
                        }
                        Caption(text: hint.text, size: 13)
                    }
                }
            }
        }
    }

    /// 横幅高度 ≈ 视口 52%，夹在 320–520（§6.4）。
    private func heroHeight(_ viewport: CGFloat) -> CGFloat {
        min(520, max(320, viewport * 0.52))
    }

    /// 首页还没内容时解释一下：连接中 / 这个源离线 / 读库失败 / 没有源。
    /// 不能只看 `core == nil`：多个源里只有一个离线时，core 仍然非空，
    /// 点那个离线源会得到一个空首页。
    private var emptyHint: (text: String, spinner: Bool)? {
        if state.connecting {
            return ("正在连接媒体源…", true)
        }

        if state.core == nil {
            if !state.hasSources {
                return ("还没有媒体源，去「服务器」添加一个。", false)
            }
            if let error = state.coreError {
                return (error, false)
            }
            return ("媒体源没有连上，去「服务器」检查一下。", false)
        }

        if !isAll {
            let connection = state.connections.first { $0.id == state.scope }
            if state.pendingConnections.contains(state.scope) {
                return ("正在连接媒体源…", true)
            }
            if connection == nil {
                return ("这个源已经不在服务器列表里了。", false)
            }
            if connection?.ok == false {
                return ("这个源没有连上，去「服务器」检查地址或账号。", false)
            }
        }

        // 已经连上、只是库列表还没回来（其它源还在连，refresh 还没跑完）。
        if state.connecting {
            return ("正在读取媒体库…", true)
        }

        if let error = state.coreError {
            return (error, false)
        }

        return nil
    }

    /// 全空引导卡：一个库都没有（刚装好、或所有源都没库）时的第一步。
    private var emptyArea: some View {
        VStack(spacing: 14) {
            Image(systemName: "play.tv")
                .font(.system(size: 34))
                .foregroundStyle(Theme.line)
            Text("接入第一个媒体库")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(Theme.text)
            Caption(text: "添加 Emby / Jellyfin / 飞牛 / SMB 服务器，海报墙立刻长出来。", size: 12.5)

            Button {
                state.page = .sources
            } label: {
                Text("去添加服务器")
                    .font(.system(size: 13.5, weight: .medium))
                    .foregroundStyle(Theme.onAccent)
                    .padding(.horizontal, 18)
                    .frame(height: 36)
                    .background(Theme.accent, in: Capsule())
            }
            .buttonStyle(.plain)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 56)
        .background(Theme.surface, in: RoundedRectangle(cornerRadius: Theme.radiusCard))
        .overlay(
            RoundedRectangle(cornerRadius: Theme.radiusCard)
                .stroke(Theme.hairline, lineWidth: 1)
        )
    }

    // MARK: - 聚焦横幅

    private func heroBanner(_ item: HeroItem, height: CGFloat) -> some View {
        ZStack(alignment: .bottomLeading) {
            bannerArt(item)

            // 左下文案压暗（§1.3 BannerScrim）：横向 70→35→0 + 底部收底 0→55。
            LinearGradient(stops: [
                .init(color: Color(hex: 0x0A0A0E, alpha: 0.70), location: 0),
                .init(color: Color(hex: 0x0A0A0E, alpha: 0.35), location: 0.45),
                .init(color: Color(hex: 0x0A0A0E, alpha: 0), location: 0.78),
            ], startPoint: .leading, endPoint: .trailing)

            LinearGradient(colors: [.clear, Color(hex: 0x0A0A0E, alpha: 0.55)],
                           startPoint: .top, endPoint: .bottom)

            VStack(alignment: .leading, spacing: 10) {
                // kicker：跨源轮播时标注这一帧来自哪台服务器。
                Text("\(item.sourceName) · 今日主推")
                    .font(.system(size: 11.5, weight: .semibold))
                    .tracking(1)
                    .foregroundStyle(Theme.onImageFaint)

                Text(item.title)
                    .font(.system(size: 30, weight: .semibold))
                    .foregroundStyle(Theme.onImageText)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)

                if !item.meta.isEmpty {
                    Text(item.meta)
                        .font(.system(size: 13))
                        .foregroundStyle(Theme.onImageSecondary)
                }

                if !item.chips.isEmpty {
                    HStack(spacing: 8) {
                        ForEach(item.chips, id: \.self) { chip in
                            bannerChip(chip)
                        }
                    }
                }

                if let overview = item.overview, !overview.isEmpty {
                    Text(overview)
                        .font(.system(size: 13.5))
                        .foregroundStyle(Theme.onImageSecondary)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: 620, alignment: .leading)
                }

                HStack(spacing: 10) {
                    heroPrimaryButton(item)

                    Button {
                        openHero()
                    } label: {
                        Text("详情")
                            .font(.system(size: 13.5, weight: .medium))
                            .foregroundStyle(Theme.onImageText)
                            .padding(.horizontal, 16)
                            .frame(height: 38)
                            .background(Theme.onImagePillBg, in: Capsule())
                            .overlay(Capsule().stroke(Theme.onImageStroke, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.top, 4)
            }
            .padding(28)
            // 让开右侧轮播圆点那一角。
            .padding(.trailing, 60)

            if heroes.count > 1 {
                HStack(spacing: 0) {
                    ForEach(heroes.indices, id: \.self) { index in
                        Circle()
                            .fill(index == heroIndex ? Color.white.opacity(0.92)
                                                     : Color.white.opacity(0.35))
                            .frame(width: 6, height: 6)
                            // 命中区撑到 12×18（视觉大小、点间距都不变）。
                            .frame(width: 12, height: 18)
                            .contentShape(Rectangle())
                            .onTapGesture {
                                withAnimation(.easeInOut(duration: 0.4)) { heroIndex = index }
                            }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .trailing)
                .padding(.trailing, 22)
                .padding(.bottom, 14)
            }

            if heroHovering && heroes.count > 1 {
                HStack {
                    bannerArrow("chevron.left") { stepHero(-1) }
                    Spacer()
                    bannerArrow("chevron.right") { stepHero(1) }
                }
                .padding(.horizontal, 16)
                .frame(maxHeight: .infinity)
            }
        }
        .frame(height: height)
        .clipShape(RoundedRectangle(cornerRadius: Theme.radiusCard))
        .contentShape(Rectangle())
        // 整块横幅都能点进详情；箭头 / 圆点 / 按钮是 Button，子视图手势优先。
        .onTapGesture { openHero() }
        .onHover { heroHovering = $0 }
        .animation(.easeInOut(duration: 0.45), value: heroIndex)
    }

    /// v3（§6.9）：有横版图整图按宽适配、不左右裁；只有海报 = 海报居中 + 同源模糊铺底。
    private func bannerArt(_ item: HeroItem) -> some View {
        AmbientArtwork(url: item.backdrop ?? item.poster,
                       corner: 0,
                       fallbackText: item.title)
    }

    private func bannerChip(_ text: String) -> some View {
        Text(text)
            .font(.system(size: 11.5))
            .foregroundStyle(Theme.onImageSecondary)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(Theme.onImagePillBg,
                        in: RoundedRectangle(cornerRadius: Theme.radiusBadge))
            .overlay(
                RoundedRectangle(cornerRadius: Theme.radiusBadge)
                    .stroke(Theme.onImageStroke, lineWidth: 1)
            )
    }

    /// 主按钮：有进度出「继续观看 · 第 N 集」，否则「播放」；
    /// 剧集且没有任何进度时先落详情让人选集。
    private func heroPrimaryButton(_ item: HeroItem) -> some View {
        Button {
            heroPlay(item)
        } label: {
            HStack(spacing: 7) {
                Image(systemName: item.resume != nil ? "play.circle.fill" : "play.fill")
                    .font(.system(size: item.resume != nil ? 16 : 12))
                Text(heroPlayLabel(item))
                    .font(.system(size: 13.5, weight: .semibold))
            }
            .foregroundStyle(Theme.inkButtonFg)
            .padding(.horizontal, 18)
            .frame(height: 38)
            .background(Theme.inkButton, in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private func heroPlayLabel(_ item: HeroItem) -> String {
        guard let resume = item.resume else { return "播放" }
        if let episode = resume.episodeNumber, episode > 0 {
            return "继续观看 · 第 \(episode) 集"
        }
        return "继续观看"
    }

    private func heroPlay(_ item: HeroItem) {
        if let resume = item.resume {
            PlayerLauncher.shared.play(record: resume)
            return
        }
        // 剧集从第 1 集播这件事交给详情页（它才知道哪集没看完、怎么连播）；
        // 电影 / 单文件直接起播。
        guard item.kind != "tv" else {
            openHero()
            return
        }
        PlayerLauncher.shared.play(itemId: item.id, startSeconds: nil)
    }

    private func bannerArrow(_ icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(Theme.onImageText)
                .frame(width: 40, height: 40)
                .background(Theme.onImagePillBg, in: Circle())
        }
        .buttonStyle(.plain)
    }

    private func stepHero(_ delta: Int) {
        guard !heroes.isEmpty else { return }
        withAnimation(.easeInOut(duration: 0.4)) {
            heroIndex = (heroIndex + delta + heroes.count) % heroes.count
        }
    }

    private func openHero() {
        guard let item = currentHero else { return }
        detailId = item.id
    }

    /// 8 秒轮播，悬停暂停（§6.4）。
    private func rotateHero() async {
        guard heroes.count > 1 else { return }
        while !Task.isCancelled {
            try? await Task.sleep(nanoseconds: 8_000_000_000)
            guard !Task.isCancelled else { return }
            if heroHovering { continue }
            withAnimation(.easeInOut(duration: 0.45)) {
                heroIndex = (heroIndex + 1) % heroes.count
            }
        }
    }

    // MARK: - 继续观看 / 媒体行

    private var continueBlock: some View {
        VStack(alignment: .leading, spacing: 11) {
            SectionTitle(text: "继续观看",
                         trailing: continueRecords.isEmpty ? nil : "\(continueRecords.count)")

            HorizontalRow(items: continueRecords, itemWidth: 316) { record in
                ContinueCard(record: record,
                             sourceName: sourceName(for: record.sourceId),
                             width: 300,
                             onPlay: { PlayerLauncher.shared.play(record: record) },
                             onOpenDetail: { openDetail(record) },
                             onClear: { clearRecord(record) })
            }
        }
    }

    private func sectionBlock(_ section: LibrarySection) -> some View {
        VStack(alignment: .leading, spacing: 11) {
            // 右侧显示库里总数，点它进库内网格（和 Windows 的「57 ›」一样）。
            SectionTitle(text: section.library.title,
                         trailing: "\(section.total)") {
                browseTarget = BrowseTarget(id: section.library.id,
                                            title: MediaText.clean(section.library.title),
                                            isLibrary: true)
            }
            // 跨源首页里不同服务器可能有同名库，悬停标一下来源。
            .help(isAll ? "\(section.library.title) · \(sourceName(for: section.library.sourceId))"
                        : section.library.title)

            if section.items.isEmpty {
                Caption(text: "这个库里还没有条目。", size: 12.5)
            } else {
                HorizontalRow(items: section.items, itemWidth: 176) { item in
                    PosterCard(item: item, width: 160) {
                        open(item)
                    }
                }
            }
        }
    }

    // MARK: - 动作

    private func open(_ item: MediaItem, id: String? = nil) {
        // 和 Windows 的 OnCardClick 一致：卡片点击一律进详情页。
        detailId = id ?? item.id
    }

    /// 「继续观看」卡片点画面进详情：单集记录跳它所属的剧，
    /// 没有父级（电影 / 单文件）就跳自己。
    private func openDetail(_ record: PlayRecord) {
        detailId = record.parentId ?? record.itemId
    }

    private func clearRecord(_ record: PlayRecord) {
        guard let core = state.core else { return }
        Task {
            try? await core.removeRecord(record.itemId)
            await state.refreshRecords()
            state.showToast("已清除观看记录")
        }
    }

    private func sourceName(for sourceId: String) -> String {
        state.settings.sources.first { $0.id == sourceId }?.name
            ?? state.connections.first { $0.id == sourceId }?.name
            ?? ""
    }

    // MARK: - 加载

    private func load() async {
        let all = isAll
        let scope = state.scope
        let scopeKey = all ? "all" : scope
        let generation = state.connectionSerial

        // 换了范围或重连过：上一个源的详情 / 网格键不能留在这一条上。
        if loadedScopeKey != scopeKey || loadedGeneration != generation {
            loadedScopeKey = scopeKey
            loadedGeneration = generation
            loadedRefreshSerial = state.homeRefreshSerial
            detailId = nil
            browseTarget = nil
            sections = []
            heroes = []
            heroIndex = 0
            // 上一条源的 Hero 补齐任务不能再往这一条上写。
            heroUpgradeTask?.cancel()
            heroUpgradeTask = nil
        } else if state.homeRefreshSerial != loadedRefreshSerial {
            // 顶栏刷新：换随机盐重排今日主推，再重拉一遍。
            loadedRefreshSerial = state.homeRefreshSerial
            refreshSalt = String(UUID().uuidString.prefix(8))
        } else if !sections.isEmpty, state.core != nil,
                  currentLibraryCount(all: all) == sections.count,
                  state.debugDetail == nil, state.debugLibrary == nil {
            // 从详情页返回时视图会重建，`.task` 跟着再跑一遍：
            // 同一个连接、首页已经有数据，直接复用，别整库重拉一遍。
            loading = false
            return
        }

        guard let core = state.core else {
            loading = false
            return
        }

        loading = true
        defer {
            // 被取消说明换了范围 / 换连接了，新 task 会自己接管 loading 状态。
            if !Task.isCancelled {
                loading = false
            }
        }

        let targetLibraries = all ? state.libraries : state.libraries(of: scope)
        var built: [LibrarySection] = []
        // 首页每行默认按「添加时间」倒序，和点进库里的默认排序一致。
        // 不传排序时各家服务器默认值不一样（飞牛入库倒序、Emby 按名称）。
        let addedQuery = ListQuery(sort: "added", descending: true)
        for library in targetLibraries {
            let page = try? await core.items(library.id, pageSize: 18, query: addedQuery)
            // 等待期间换了范围：这一页是旧的，不能再铺上来。
            guard !Task.isCancelled, loadedScopeKey == scopeKey else { return }
            built.append(LibrarySection(library: library,
                                        items: page?.items ?? [],
                                        total: page?.total ?? 0))
        }
        guard !Task.isCancelled, loadedScopeKey == scopeKey else { return }
        sections = built

        heroes = buildHeroPool(from: built)
        heroIndex = 0
        startHeroUpgrade(built, scopeKey: scopeKey)

        // 截图巡检：直接打开某个条目 / 某个库。
        if let detail = state.debugDetail {
            detailId = detail
        } else if let library = state.debugLibrary {
            NSLog("[DebugLibrary] want=%@ have=%@", library,
                  built.map { $0.library.id }.joined(separator: ","))
            if let section = built.first(where: { $0.library.id == library }) {
                browseTarget = BrowseTarget(id: section.library.id,
                                            title: MediaText.clean(section.library.title),
                                            isLibrary: true)
            }
        }
    }

    private func currentLibraryCount(all: Bool) -> Int {
        all ? state.libraries.count : state.libraries(of: state.scope).count
    }

    // MARK: - 今日主推取数（§6.4）

    /// 每源 1–2 条候选（最近 14 天内入库的第一页即「近新增」）：
    /// 与继续观看去重、同标题跨源去重（优先高清源）、无海报不进横幅。
    private func buildHeroPool(from built: [LibrarySection]) -> [HeroItem] {
        let shown = shownRecordIds()
        var pool: [HeroItem] = []
        var titleSlot: [String: Int] = [:]
        var perSource: [String: Int] = [:]

        for section in built {
            let sourceId = section.library.sourceId
            for item in section.items where !item.isFolder {
                guard perSource[sourceId, default: 0] < 2 else { break }
                // 无海报不进横幅（§6.4）。
                guard hasArt(item) else { continue }
                // 与继续观看去重：出现在那一行里的不进主推。
                if shown.contains(item.id) { continue }
                if let parentId = item.parentId, shown.contains(parentId) { continue }

                let key = normalizedTitle(item.title)
                if let slot = titleSlot[key] {
                    // 同标题跨源去重：保留清晰度更高的那条。
                    if resRank(item.resolution) > resRank(pool[slot].chips.first) {
                        pool[slot] = makeHero(item)
                    }
                    continue
                }

                titleSlot[key] = pool.count
                pool.append(makeHero(item))
                perSource[sourceId, default: 0] += 1
            }
        }
        return dailySorted(pool)
    }

    private func makeHero(_ item: MediaItem) -> HeroItem {
        var hero = heroItem(from: item)
        hero.resume = resumeRecord(for: hero.id)
        return hero
    }

    /// 「继续观看」行里露出的记录（含剧集父级 id）：这些不进主推。
    private func shownRecordIds() -> Set<String> {
        var ids = Set<String>()
        for record in continueRecords {
            ids.insert(record.itemId)
            if let parent = record.parentId { ids.insert(parent) }
        }
        return ids
    }

    /// 未看完的旧记录：给横幅主按钮「继续观看 · 第 N 集」用。
    private func resumeRecord(for itemId: String) -> PlayRecord? {
        state.records.first { record in
            guard record.itemId == itemId || record.parentId == itemId else { return false }
            guard record.durationSeconds > 0 else { return false }
            let progress = Double(record.positionSeconds) / Double(record.durationSeconds)
            return progress > 0.01 && progress < 0.98
        }
    }

    private func hasArt(_ item: MediaItem) -> Bool {
        !(item.posterPath ?? "").isEmpty
    }

    private func normalizedTitle(_ title: String) -> String {
        MediaText.clean(title).lowercased()
            .replacingOccurrences(of: " ", with: "")
    }

    /// 清晰度档位：4K > 1080 > 未知。同标题跨源去重时优先高清。
    private func resRank(_ resolution: String?) -> Int {
        guard let resolution = resolution?.uppercased(), !resolution.isEmpty else { return 0 }
        if resolution.contains("4K") || resolution.contains("2160") { return 3 }
        if resolution.contains("1080") { return 2 }
        return 1
    }

    /// 当天稳定排序（§6.4）：有横版图优先，同组按 `hash(当天 + 盐 + itemId)`——
    /// 当天刷不变、隔天换血；刷新按钮换盐即重排。
    private func dailySorted(_ pool: [HeroItem]) -> [HeroItem] {
        let day = Self.dayTag
        func key(_ id: String) -> UInt64 {
            var hash: UInt64 = 0xcbf2_9ce4_8422_2325
            for byte in "\(day)#\(refreshSalt)#\(id)".utf8 {
                hash ^= UInt64(byte)
                hash = hash &* 0x0000_0100_0000_01b3
            }
            return hash
        }
        return pool.sorted { lhs, rhs in
            let lhsHas = (lhs.backdrop ?? "").isEmpty ? 0 : 1
            let rhsHas = (rhs.backdrop ?? "").isEmpty ? 0 : 1
            if lhsHas != rhsHas { return lhsHas > rhsHas }
            if lhsHas == 0, lhs.rating != rhs.rating { return lhs.rating > rhs.rating }
            return key(lhs.id) < key(rhs.id)
        }
    }

    private static let dayTag: String = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: Date())
    }()

    private func heroMeta(_ item: MediaItem) -> String {
        var parts: [String] = []
        if let year = item.year { parts.append("\(year)") }
        if let count = item.episodeCount ?? item.localEpisodeCount, count > 0 {
            parts.append("\(count) 集")
        } else if let runtime = MediaText.runtime(item.runtimeSeconds) {
            parts.append(runtime)
        }
        if let rating = item.rating, rating > 0 {
            parts.append(String(format: "%.1f 分", rating))
        }
        return parts.joined(separator: " · ")
    }

    private func heroItem(from item: MediaItem) -> HeroItem {
        HeroItem(
            id: item.id,
            title: MediaText.clean(item.title),
            meta: heroMeta(item),
            overview: item.overview,
            chips: [item.resolution].compactMap { $0 }.filter { !$0.isEmpty },
            backdrop: item.backdropPath,
            poster: item.posterPath,
            kind: item.kind,
            sourceId: item.sourceId,
            sourceName: sourceName(for: item.sourceId),
            rating: item.rating ?? 0
        )
    }

    /// 详情接口回来后的合并：换横版图 / 简介 / 评分，源与进度信息保留。
    private func mergeHero(_ base: HeroItem, _ detail: MediaDetail) -> HeroItem {
        var meta: [String] = []
        if let rating = detail.rating, rating > 0 {
            meta.append(String(format: "%.1f 分", rating))
        }
        if let date = detail.releaseDate, date.count >= 4 {
            meta.append(String(date.prefix(4)))
        }
        let kind = MediaText.kindLabel(detail.kind)
        if !kind.isEmpty { meta.append(kind) }
        let episodes = (detail.localEpisodeCount ?? 0) > 1
            ? detail.localEpisodeCount
            : detail.episodeCount
        if let episodes, episodes > 1 { meta.append("\(episodes) 集") }

        let chips = [detail.resolution, detail.colorRange, detail.audioType]
            .compactMap { $0?.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }

        return HeroItem(
            id: base.id,
            title: MediaText.clean(detail.title),
            meta: meta.joined(separator: " · "),
            overview: detail.overview?.replacingOccurrences(
                of: #"\s+"#, with: " ", options: .regularExpression),
            chips: chips.isEmpty ? base.chips : chips,
            backdrop: (detail.backdropPath?.isEmpty == false) ? detail.backdropPath : base.backdrop,
            poster: (detail.posterPath?.isEmpty == false) ? detail.posterPath : base.poster,
            kind: detail.kind.isEmpty ? base.kind : detail.kind,
            sourceId: base.sourceId,
            sourceName: base.sourceName,
            rating: detail.rating ?? base.rating,
            resume: base.resume
        )
    }

    // MARK: - Hero 补齐

    /// 列表接口给的 `backdrops` 在飞牛上是空的，横版图只有详情接口才有。
    /// 照 Windows 的做法：先用列表数据出首屏，再在后台拉详情补齐。
    private func startHeroUpgrade(_ built: [LibrarySection], scopeKey: String) {
        heroUpgradeTask?.cancel()
        heroUpgradeTask = Task { await upgradeHeroes(built, scopeKey: scopeKey) }
    }

    private func upgradeHeroes(_ built: [LibrarySection], scopeKey: String) async {
        guard let core = state.core else { return }

        // 评分兜底（§6.4）：某源第一页一条候选都没配上（全是目录 / 全无海报）时，
        // 拿「库内最高评分」补一条。
        if !Task.isCancelled {
            let covered = Set(heroes.map(\.sourceId))
            var pool = heroes
            for section in built where !covered.contains(section.library.sourceId) {
                let query = ListQuery(sort: "rating", descending: true)
                guard let paged = try? await core.items(section.library.id, pageSize: 12, query: query),
                      !Task.isCancelled, loadedScopeKey == scopeKey else { return }
                let shown = shownRecordIds()
                if let item = paged.items.first(where: { !$0.isFolder && hasArt($0)
                    && !shown.contains($0.id) && !($0.parentId.map { shown.contains($0) } ?? false) }) {
                    pool.append(makeHero(item))
                }
            }
            if pool.count != heroes.count {
                pool = dailySorted(pool)
                applyHeroes(pool)
            }
        }

        // 横版图 / 简介补齐：分批取详情、拿到一批就换一次图。
        // 核心调用排在同一条串行队列上，一次等 6 条要十几秒。
        var upgraded: [String: HeroItem] = [:]

        func collect(_ batchIds: ArraySlice<String>) async {
            let details = await withTaskGroup(of: MediaDetail?.self) { group in
                for id in batchIds {
                    group.addTask { try? await core.detail(id) }
                }
                var found: [MediaDetail] = []
                for await detail in group {
                    if let detail { found.append(detail) }
                }
                return found
            }
            guard !Task.isCancelled, loadedScopeKey == scopeKey else { return }

            for detail in details {
                guard let base = heroes.first(where: { $0.id == detail.id }) else { continue }
                upgraded[detail.id] = mergeHero(base, detail)
            }
            if !upgraded.isEmpty { applyMerged(upgraded) }
        }

        let ids = heroes.map(\.id)
        for batch in stride(from: 0, to: ids.count, by: 3) {
            let slice = ids[batch..<min(batch + 3, ids.count)]
            await collect(slice)
            guard !Task.isCancelled, loadedScopeKey == scopeKey else { return }
        }

        // 候选全是「只有竖版海报」：按类型抽电影 / 剧集详情找横版图，
        // 凑够 3 张带横版图的就收手（跨源首页每个库最多抽一轮，别铺太开）。
        if !heroes.contains(where: { !($0.backdrop ?? "").isEmpty }) {
            var foundCount = 0
            outer: for section in built.prefix(4) {
                for kind in ["movie", "tv"] {
                    guard !Task.isCancelled, loadedScopeKey == scopeKey else { return }
                    let query = ListQuery(kinds: [kind], sort: "added", descending: true)
                    guard let paged = try? await core.items(section.library.id, page: 1,
                                                            pageSize: 24, query: query),
                          !paged.items.isEmpty else { continue }

                    // 抽样顺序也走当天哈希：截图巡检和隔天再看都是稳定的。
                    let candidates = dailySorted(paged.items.filter { !$0.isFolder }
                        .map { heroItem(from: $0) }).prefix(9)
                    var sampled: [HeroItem] = []
                    for hero in candidates {
                        guard let detail = try? await core.detail(hero.id),
                              !Task.isCancelled, loadedScopeKey == scopeKey else { return }
                        guard !(detail.backdropPath ?? "").isEmpty else { continue }
                        let merged = mergeHero(hero, detail)
                        // 有旧进度的不进主推（主按钮规则只给「继续观看」行之外的漏网之鱼）。
                        if merged.resume == nil { sampled.append(merged) }
                        if sampled.count >= 3 { break }
                    }
                    if !sampled.isEmpty {
                        var pool = heroes
                        for hero in sampled where !pool.contains(where: { $0.id == hero.id }) {
                            pool.append(hero)
                        }
                        applyHeroes(dailySorted(pool))
                        foundCount += sampled.count
                        if foundCount >= 3 { break outer }
                    }
                }
            }
        }
    }

    /// 把补好详情的条目原地换掉，保持当前停在同一条上。
    private func applyMerged(_ upgraded: [String: HeroItem]) {
        let currentId = currentHero?.id
        heroes = heroes.map { upgraded[$0.id] ?? $0 }
        restoreHeroIndex(currentId)
    }

    private func applyHeroes(_ incoming: [HeroItem]) {
        let currentId = currentHero?.id
        heroes = Array(incoming.prefix(8))
        restoreHeroIndex(currentId)
    }

    private func restoreHeroIndex(_ id: String?) {
        if let id, let index = heroes.firstIndex(where: { $0.id == id }) {
            heroIndex = index
        } else {
            heroIndex = 0
        }
    }
}
