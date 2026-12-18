//! 三端共享的界面规格（尺寸 + 字号层级）。
//!
//! 为什么要放在 core：macOS / Windows / Android 各自写一套常量，就会出现
//! 「我的媒体 300×150 / 248×124 / 200×100」这种同一张卡三种尺寸的问题。
//! 这里给出**唯一的数值来源**，三端只做单位换算：
//!
//! - macOS 用 pt，1:1 采用；
//! - Windows 用 DIP，1:1 采用；
//! - Android 用 dp/sp，1:1 采用。
//!
//! 也就是说：**这三个数字在三端是同一个数**，不做等比缩放。
//! 屏幕更窄时（手机）由各端按「可容纳几张卡」取舍列表密度，
//! 但单张卡、hero 高度、间距必须取同一份值。
//!
//! 数值以 `docs/UI-DESIGN.md` 的层级表为准；改这里等于改三端。

use serde::Serialize;

/// 卡片 / 横幅的尺寸与间距（单位：pt = DIP = dp）。
#[derive(Clone, Copy, Serialize)]
pub struct Metrics {
    /// 首页 hero 横幅高度：视口的 58%，夹在 360–560。
    pub hero_min_height: f32,
    pub hero_max_height: f32,
    pub hero_viewport_ratio: f32,
    /// 继续观看卡：宽 × 高（16:9 画面部分）。
    pub continue_card_width: f32,
    pub continue_card_height: f32,
    /// 「我的媒体」合集卡：宽 × 高（2:1）。
    pub library_card_width: f32,
    pub library_card_height: f32,
    /// 合集卡圆角。
    pub library_card_radius: f32,
    /// 横向行内卡片间距。
    pub row_span: f32,
    /// 区块之间（竖向）的间距。
    pub section_gap: f32,
    /// 页面左右留白。
    pub page_margin: f32,
    /// 海报行里的卡片宽度（单库一行）。
    pub poster_card_width: f32,
    /// 窄屏（手机）系数：视口宽度小于 `narrow_breakpoint` 时，
    /// 卡片按这个比例缩小，否则一行只能放下一张。
    ///
    /// 2/3 让 300×150 变成 200×100——这正是手机上一屏能放 2 张的宽度。
    /// 桌面临界值以下才会用到，所以「三端同一个数」在大屏上完全成立。
    pub narrow_scale: f32,
    /// 窄屏阈值（pt / dp / DIP）。
    pub narrow_breakpoint: f32,
    /// 窄屏 hero 高度：竖屏手机没有「视口 58%」的余量，
    /// 0.58 × 914dp 会占掉整屏一半以上，所以窄屏固定一个值。
    /// 规则在 `hero_height_for(viewport_height, viewport_width)` 里统一判。
    pub hero_narrow_height: f32,
}

impl Default for Metrics {
    fn default() -> Self {
        Self {
            hero_min_height: 360.0,
            hero_max_height: 560.0,
            hero_viewport_ratio: 0.58,
            continue_card_width: 300.0,
            continue_card_height: 169.0,
            library_card_width: 300.0,
            library_card_height: 150.0,
            library_card_radius: 12.0,
            row_span: 16.0,
            section_gap: 32.0,
            page_margin: 40.0,
            poster_card_width: 160.0,
            narrow_scale: 2.0 / 3.0,
            narrow_breakpoint: 600.0,
            hero_narrow_height: 392.0,
        }
    }
}

impl Metrics {
    /// 给定视口高度，算出 hero 应该多高（宽屏规则：视口比例 + 上下限）。
    pub fn hero_height(&self, viewport: f32) -> f32 {
        (viewport * self.hero_viewport_ratio)
            .clamp(self.hero_min_height, self.hero_max_height)
    }

    /// 三端唯一入口：宽屏按视口比例，窄屏取固定高度。
    ///
    /// 只看视口**宽度**判窄屏（和卡片缩放同一条阈值），
    /// 所以同一台设备上「卡片缩小」和「hero 改固定高」永远同时发生。
    pub fn hero_height_for(&self, viewport_height: f32, viewport_width: f32) -> f32 {
        if viewport_width < self.narrow_breakpoint {
            self.hero_narrow_height
        } else {
            self.hero_height(viewport_height)
        }
    }

    /// 合集卡的宽高比（渲染封面时用同一个比例，别在渲染器里另写一份）。
    pub fn library_aspect(&self) -> f32 {
        self.library_card_width / self.library_card_height
    }

    /// 该视口宽度下，卡片实际用的缩放（窄屏 2/3，桌面 1）。
    pub fn scale(&self, viewport_width: f32) -> f32 {
        if viewport_width < self.narrow_breakpoint { self.narrow_scale } else { 1.0 }
    }

    /// 合集卡在该视口下的实际宽高。
    pub fn library_card(&self, viewport_width: f32) -> (f32, f32) {
        let k = self.scale(viewport_width);
        (self.library_card_width * k, self.library_card_height * k)
    }

    /// 继续观看卡在该视口下的实际宽高。
    pub fn continue_card(&self, viewport_width: f32) -> (f32, f32) {
        let k = self.scale(viewport_width);
        (self.continue_card_width * k, self.continue_card_height * k)
    }
}

/// 五级字号层级（单位：pt = DIP = sp）。
///
/// 只允许用这五档 + hero 的显示级标题。卡片标题**永远取 `card`**，
/// 不随字数缩放、不因两字变大——这是用户反复强调的一条。
#[derive(Clone, Copy, Serialize)]
pub struct TypeScale {
    /// 页面标题（「服务器」「记录」这类整页标题）。
    pub page: f32,
    /// 区块标题（「继续观看」「我的媒体」）。
    pub section: f32,
    /// 卡片标题（海报名、合集库名、继续观看的标题）。
    pub card: f32,
    /// 副标题（卡片第二行「还剩 1:23:51」、简介）。
    pub subtitle: f32,
    /// 元信息（年份 / 集数 / 分辨率这类）。
    pub meta: f32,
    /// 徽章 / 小标签。
    pub badge: f32,
}

impl Default for TypeScale {
    fn default() -> Self {
        Self {
            page: 27.0,
            section: 16.0,
            card: 14.0,
            subtitle: 12.5,
            meta: 12.5,
            badge: 11.5,
        }
    }
}

/// 设计令牌总表（UI-DESIGN.md v4 §8）：**三端唯一的数值来源**。
///
/// 字号阶梯、圆角四档、间距、控件尺寸、播放浮层与顶栏高度全在这张表里；
/// 各端令牌文件（macOS `Theme.swift`、Windows `AppTheme.xaml`、
/// Android `DvTheme.kt`）只做引用 / 换算，不再各自写一套数。
/// 带 `_android` 后缀的字段是 Android 端的换算值（手机正文、Gutter 等
/// 与桌面不同），其余三端同一个数。
///
/// 硬规则（v4 §1 / §7）：字号**禁用 12 / 13 / 15**；圆角只有
/// 14 / 12 / 9 / 6 四档 + Capsule。单测会盯着这两条。
#[derive(Clone, Copy, Serialize)]
pub struct Tokens {
    // —— 字号阶梯（桌面 pt；Android sp 同值，例外见 _android）——
    /// 页面标题（「服务器」「设置」这类整页标题）。
    pub type_page: f32,
    /// 详情页片名（整页唯一最大号）。桌面 27。
    pub type_display: f32,
    /// 详情页片名（Android 30，字重更粗的补偿）。
    pub type_display_android: f32,
    /// 卡片 / 区块标题。
    pub type_section: f32,
    /// 列表行主标题（设置项、集名）。
    pub type_card: f32,
    /// 按钮 / 输入 / 分段控件。
    pub type_control: f32,
    /// 说明 / 次级文字。
    pub type_caption: f32,
    /// 状态 / 角标文字。
    pub type_micro: f32,
    /// 大号数字（集数 / 码率 / 时长）。§2 Numeral 档，桌面 / Android 同值。
    pub type_numeral: f32,
    /// 视频画面角标（§2 Badge 档，桌面 10.5）。
    pub type_badge: f32,
    /// Android 角标只到缩略图角标这一处，用 9（§2 Android 列）；
    /// 画面角标仍走 [Self::type_badge]。
    pub type_badge_android: f32,

    // —— 圆角四档 + Capsule ——
    /// 设置卡 / 播放面板。
    pub radius_card: f32,
    /// 海报 / 面板内容卡。
    pub radius_poster: f32,
    /// 输入 / chip / 分段。
    pub radius_control: f32,
    /// 角标。
    pub radius_badge: f32,
    /// 胶囊（高度一半以上即归这档，不是新档位）。
    pub radius_capsule: f32,

    // —— 间距阶梯 ——
    /// 页面左右边距（对称）。桌面 40。
    pub space_gutter: f32,
    /// 页面左右边距（Android Gutter 18）。
    pub space_gutter_android: f32,
    /// 卡内 padding。桌面 16。
    pub space_card_pad: f32,
    /// 卡内 padding（Android 12）。
    pub space_card_pad_android: f32,
    /// 卡内行间距。桌面 14。
    pub space_row_gap: f32,
    /// 卡内行间距（Android 12）。
    pub space_row_gap_android: f32,
    /// 分隔线上下 margin（单值，全端统一）。
    pub space_divider_margin: f32,

    // —— 控件尺寸 ——
    /// 输入框高（设置页 / 搜索框 / 菜单项同档）。
    pub ctrl_input_h: f32,
    /// 开关轨道宽（三端已一致）。
    pub ctrl_switch_track_w: f32,
    /// 开关轨道高。
    pub ctrl_switch_track_h: f32,
    /// 开关旋钮直径。
    pub ctrl_switch_knob: f32,
    /// 右键 / 弹出菜单项高。
    pub ctrl_menu_item_h: f32,

    // —— 播放浮层 ——
    /// 播放面板宽（桌面固定 380）。
    pub panel_width: f32,
    /// 播放面板宽上限（Android ≤38% 屏宽）。
    pub panel_width_ratio: f32,
    /// 播放面板高上限（桌面 580）。
    pub panel_max_h: f32,
    /// 播放面板高上限（Android ≤76% 屏高）。
    pub panel_max_h_ratio: f32,
    /// 播放顶栏高（三端统一，裁决写死 48）。
    pub chrome_top_h: f32,
}

impl Default for Tokens {
    fn default() -> Self {
        Self {
            type_page: 27.0,
            type_display: 27.0,
            type_display_android: 30.0,
            type_section: 16.0,
            type_card: 14.0,
            type_control: 13.5,
            type_caption: 12.5,
            type_micro: 11.5,
            type_numeral: 17.0,
            type_badge: 10.5,
            type_badge_android: 9.0,
            radius_card: 14.0,
            radius_poster: 12.0,
            radius_control: 9.0,
            radius_badge: 6.0,
            radius_capsule: 99.0,
            space_gutter: 40.0,
            space_gutter_android: 18.0,
            space_card_pad: 16.0,
            space_card_pad_android: 12.0,
            space_row_gap: 14.0,
            space_row_gap_android: 12.0,
            space_divider_margin: 8.0,
            ctrl_input_h: 34.0,
            ctrl_switch_track_w: 44.0,
            ctrl_switch_track_h: 26.0,
            ctrl_switch_knob: 20.0,
            ctrl_menu_item_h: 34.0,
            panel_width: 380.0,
            panel_width_ratio: 0.38,
            panel_max_h: 580.0,
            panel_max_h_ratio: 0.76,
            chrome_top_h: 48.0,
        }
    }
}

/// hero 上的显示级字号：只由横幅高度决定，同样不随字数变化。
pub fn hero_title_size(hero_height: f32) -> f32 {
    (hero_height * 0.125).clamp(40.0, 64.0)
}

/// 英文原名 = 中文标题 × 0.34。
pub fn hero_subtitle_size(hero_height: f32) -> f32 {
    (hero_title_size(hero_height) * 0.34).round()
}

/// 整份界面规格，一次返回给三端。
#[derive(Clone, Copy, Serialize)]
pub struct Layout {
    pub metrics: Metrics,
    pub type_scale: TypeScale,
    /// v4 设计令牌总表（§8 的 21 项 + 各端换算值）。
    pub tokens: Tokens,
}

impl Default for Layout {
    fn default() -> Self {
        Self {
            metrics: Metrics::default(),
            type_scale: TypeScale::default(),
            tokens: Tokens::default(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn metrics_are_single_sourced_for_every_platform() {
        let layout = Layout::default();
        // 这三个数字就是三端要用的同一个值：改这里必须同时是「三端一致」。
        assert_eq!(layout.metrics.library_card_width, 300.0);
        assert_eq!(layout.metrics.library_card_height, 150.0);
        assert_eq!(layout.metrics.continue_card_width, 300.0);
        // 合集卡是 2:1：渲染封面时也用这个比例，避免卡片和画布对不上。
        assert!((layout.metrics.library_aspect() - 2.0).abs() < f32::EPSILON);
    }

    #[test]
    fn narrow_screens_scale_cards_by_the_same_factor() {
        let metrics = Metrics::default();
        // 桌面：原尺寸。
        assert_eq!(metrics.library_card(1440.0), (300.0, 150.0));
        assert_eq!(metrics.continue_card(1440.0), (300.0, 169.0));
        // 手机（< 600）：按 2/3，得到 200×100 —— 一屏两张。
        assert_eq!(metrics.library_card(411.0), (200.0, 100.0));
        assert!((metrics.continue_card(411.0).0 - 200.0).abs() < 0.01);
        // 比例不因缩放而变：合集卡永远是 2:1。
        let (w, h) = metrics.library_card(411.0);
        assert!((w / h - 2.0).abs() < 1e-5);
    }

    #[test]
    fn narrow_screens_use_one_rule_for_cards_and_hero() {
        let metrics = Metrics::default();
        // 手机（411×914dp）：hero 固定 392，卡片按 2/3。
        assert_eq!(metrics.hero_height_for(914.0, 411.0), 392.0);
        assert_eq!(metrics.library_card(411.0), (200.0, 100.0));
        // 桌面（1440×900）：hero 走比例，卡片原尺寸。
        assert_eq!(metrics.hero_height_for(900.0, 1440.0), 522.0_f32.min(560.0));
        assert_eq!(metrics.library_card(1440.0), (300.0, 150.0));
        // 判定只看宽度：宽视口（914）即使高度只有 411，也走宽屏规则（比例后夹到下限 360）。
        assert_eq!(metrics.hero_height_for(411.0, 914.0), 360.0);
    }

    #[test]
    fn hero_height_is_clamped() {
        let metrics = Metrics::default();
        assert_eq!(metrics.hero_height(400.0), 360.0);   // 400*0.58=232 → 抬到下限
        assert_eq!(metrics.hero_height(800.0), 464.0);   // 中间段按比例
        assert_eq!(metrics.hero_height(2000.0), 560.0);  // 上限
    }

    #[test]
    fn type_scale_is_ordered() {
        let t = TypeScale::default();
        assert!(t.page > t.section && t.section > t.card);
        assert!(t.card > t.subtitle && t.subtitle >= t.meta);
        assert!(t.meta > t.badge);
    }

    #[test]
    fn token_table_is_the_single_source_of_truth() {
        let t = Tokens::default();
        // §8 的 21 项，逐项钉死：改这张表等于改三端，单测是最后一道闸。
        assert_eq!(t.type_page, 27.0);
        assert_eq!(t.type_display, 27.0);
        assert_eq!(t.type_section, 16.0);
        assert_eq!(t.type_card, 14.0);
        assert_eq!(t.type_control, 13.5);
        assert_eq!(t.type_caption, 12.5);
        assert_eq!(t.type_micro, 11.5);
        assert_eq!(t.type_numeral, 17.0);
        assert_eq!(t.type_badge, 10.5);
        assert_eq!(t.radius_card, 14.0);
        assert_eq!(t.radius_poster, 12.0);
        assert_eq!(t.radius_control, 9.0);
        assert_eq!(t.radius_badge, 6.0);
        assert_eq!(t.radius_capsule, 99.0);
        assert_eq!(t.space_gutter, 40.0);
        assert_eq!(t.space_card_pad, 16.0);
        assert_eq!(t.space_row_gap, 14.0);
        assert_eq!(t.space_divider_margin, 8.0);
        assert_eq!(t.ctrl_input_h, 34.0);
        assert_eq!(t.ctrl_menu_item_h, 34.0);
        assert_eq!(t.panel_width, 380.0);
        assert_eq!(t.panel_max_h, 580.0);
        assert_eq!(t.chrome_top_h, 48.0);
    }

    #[test]
    fn android_overrides_differ_only_where_platform_demands() {
        let t = Tokens::default();
        // 手机正文 / Gutter / 卡内距 / 行距是平台惯例，与桌面不同源但同源登记。
        assert_eq!(t.type_display_android, 30.0);
        assert_eq!(t.type_badge_android, 9.0);
        assert_eq!(t.space_gutter_android, 18.0);
        assert_eq!(t.space_card_pad_android, 12.0);
        assert_eq!(t.space_row_gap_android, 12.0);
        assert!((t.panel_width_ratio - 0.38).abs() < f32::EPSILON);
        assert!((t.panel_max_h_ratio - 0.76).abs() < f32::EPSILON);
    }

    #[test]
    fn type_ladder_has_no_forbidden_sizes() {
        let t = Tokens::default();
        let ladder = [t.type_page, t.type_display, t.type_section, t.type_card,
                      t.type_control, t.type_caption, t.type_micro,
                      t.type_numeral, t.type_badge, t.type_badge_android];
        // v4 §1：12 / 13 / 15 全端禁用；层级必须严格递减。
        for size in ladder {
            assert!(size != 12.0 && size != 13.0 && size != 15.0, "越档字号 {size}");
        }
        assert!(t.type_page > t.type_section
            && t.type_section > t.type_card
            && t.type_card > t.type_control
            && t.type_control > t.type_caption
            && t.type_caption > t.type_micro);
    }

    #[test]
    fn radii_are_only_the_four_tiers_plus_capsule() {
        let t = Tokens::default();
        let tiers = [t.radius_card, t.radius_poster, t.radius_control,
                     t.radius_badge, t.radius_capsule];
        for r in tiers {
            assert!(r == 14.0 || r == 12.0 || r == 9.0 || r == 6.0 || r == 99.0,
                    "越档圆角 {r}");
        }
        assert!(t.radius_card > t.radius_poster
            && t.radius_poster > t.radius_control
            && t.radius_control > t.radius_badge);
    }

    #[test]
    fn layout_json_carries_tokens_for_each_platform() {
        let json = serde_json::to_string(&Layout::default()).unwrap();
        // 三端经 dv_ui_layout 拿的就是这份 JSON：字段名是跨端契约。
        assert!(json.contains("\"tokens\""));
        assert!(json.contains("\"chrome_top_h\":48"));
        assert!(json.contains("\"type_caption\":12.5"));
    }

    #[test]
    fn hero_titles_never_scale_with_text_length() {
        // 只由横幅高度决定：同一个高度永远得到同一个字号。
        assert_eq!(hero_title_size(464.0), 58.0);
        assert_eq!(hero_title_size(464.0), hero_title_size(464.0));
        // 夹在 40–64：极窄 / 极宽的窗口都不会跑出层级。
        assert_eq!(hero_title_size(100.0), 40.0);
        assert_eq!(hero_title_size(2000.0), 64.0);
        assert_eq!(hero_subtitle_size(464.0), 20.0);
    }
}
