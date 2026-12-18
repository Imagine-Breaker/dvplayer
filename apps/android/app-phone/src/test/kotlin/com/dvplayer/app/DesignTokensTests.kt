package com.dvplayer.app

import com.dvplayer.design.DvRadius
import com.dvplayer.design.DvSpace
import com.dvplayer.design.DvType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 设计令牌对账（UI-DESIGN v4 §11 / 审计批 2）：
 *
 * 数值单一来源是共享核心 `core/media/src/layout.rs` 的 `Tokens`；Android 端
 * `design/DvTheme.kt` 的 DvRadius / DvSpace / DvType 只做引用 / 换算。这边改
 * 了一个数而核心没改（或反过来），这里直接红。
 *
 * 与 macOS 批 1 的 DesignTokensTests 不同：Android 的 JVM 单测没有 native
 * （libmpv 不参与），所以核心值直接解析 layout.rs 源码的 `Tokens::default()`
 * 字面量，而不是走 `dv_ui_layout()` FFI。
 *
 * 外加两条源码扫尾硬规则（v4 §1 / §7）：
 *  - 字号禁裸 12 / 13 / 15（及裸 9 / 10 / 9.5——小字号只能走 DvType 令牌）；
 *  - 圆角只有 14 / 12 / 9 / 6 四档 + Capsule，禁止裸 dp 值（percent 圆 /
 *    CircleShape 属圆形族，不在档位规则内）。
 */
class DesignTokensTests {

    // ---------------------------------------------------------------- 解析

    private fun repoRoot(): File {
        // gradle 单测的工作目录是模块目录（apps/android/app-phone）；兜底再往上找。
        val cwd = System.getProperty("user.dir") ?: "."
        var dir: File? = File(cwd)
        while (dir != null) {
            if (File(dir, "core/media/src/layout.rs").isFile) return dir
            dir = dir.parentFile
        }
        throw AssertionError("找不到 core/media/src/layout.rs（自 $cwd 向上）")
    }

    /** layout.rs `impl Default for Tokens` 块里的 `字段: 数值` 表。 */
    private fun coreTokens(): Map<String, Double> {
        val text = File(repoRoot(), "core/media/src/layout.rs").readText()
        val block = Regex("impl Default for Tokens \\{.*?\\}", RegexOption.DOT_MATCHES_ALL).find(text)
            ?: throw AssertionError("layout.rs 里找不到 impl Default for Tokens")
        val out = HashMap<String, Double>()
        Regex("(\\w+):\\s*([0-9]+(?:\\.[0-9]+)?)\\s*,").findAll(block.value).forEach { m ->
            out[m.groupValues[1]] = m.groupValues[2].toDouble()
        }
        assertTrue("layout.rs Tokens 解析结果异常（字段太少）", out.size >= 25)
        return out
    }

    private fun expect(tokens: Map<String, Double>, key: String, android: Float) {
        val core = tokens[key] ?: throw AssertionError("核心 tokens 缺少字段 $key")
        assertEquals("令牌 $key：核心 $core ≠ Android $android", core.toDouble(), android.toDouble(), 1e-4)
    }

    // ---------------------------------------------------------------- 字号

    @Test
    fun typeScaleMatchesCore() {
        val t = coreTokens()
        expect(t, "type_page", DvType.PageTitle.fontSize.value)
        expect(t, "type_display_android", DvType.Display.fontSize.value)
        expect(t, "type_section", DvType.SectionTitle.fontSize.value)
        expect(t, "type_card", DvType.CardTitle.fontSize.value)
        expect(t, "type_control", DvType.Control.fontSize.value)
        expect(t, "type_caption", DvType.Caption.fontSize.value)
        expect(t, "type_micro", DvType.Micro.fontSize.value)
        expect(t, "type_numeral", DvType.Numeral.fontSize.value)
    }

    /** Android 端例外字号：核心表登记或文档裁决，不私抄数值。 */
    @Test
    fun androidOnlyTypeStepsArePinned() {
        // v4 §11.1：手机正文惯例 15sp（桌面正文 13.5–14），只用于手机端正文。
        assertEquals(15f, DvType.Body.fontSize.value, 1e-4f)
        // 缩略图角标 9sp（§2 Android 列）：核心表 type_badge_android 登记。
        expect(coreTokens(), "type_badge_android", DvType.Badge.fontSize.value)
        // 画面角标档 10.5（§2 Badge 档）：Android 无对应用法，钉死核心值防漂移。
        assertEquals(10.5, coreTokens()["type_badge"] ?: 0.0, 1e-4)
    }

    // ---------------------------------------------------------------- 圆角

    @Test
    fun radiiMatchCore() {
        val t = coreTokens()
        expect(t, "radius_card", DvRadius.Card.value)
        expect(t, "radius_poster", DvRadius.Poster.value)
        expect(t, "radius_control", DvRadius.Control.value)
        expect(t, "radius_badge", DvRadius.Badge.value)
        expect(t, "radius_capsule", DvRadius.Capsule.value)
    }

    @Test
    fun panelRadiusIsDocumentedAndroidException() {
        // v4 §11.5：播放顶部大面板 / 底部抽屉的 Android 裁决值 16，不进四档表。
        assertEquals(16f, DvRadius.Panel.value, 1e-4f)
    }

    // ---------------------------------------------------------------- 间距

    @Test
    fun spacingMatchesCore() {
        val t = coreTokens()
        expect(t, "space_gutter_android", DvSpace.Gutter.value)
        expect(t, "space_card_pad_android", DvSpace.CardPad.value)
        expect(t, "space_row_gap_android", DvSpace.RowGap.value)
        expect(t, "space_divider_margin", DvSpace.DividerMargin.value)
        // v4 §11.5 裁决写死：播放顶栏高三端统一 48。
        expect(t, "chrome_top_h", DvSpace.ChromeTopHeight.value)
    }

    // ---------------------------------------------------------------- 硬规则扫尾

    private fun kotlinSources(): List<File> {
        val root = repoRoot()
        val dirs = listOf(
            File(root, "apps/android/ui-phone/src/main"),
            File(root, "apps/android/design/src/main"),
            File(root, "apps/android/app-phone/src/main"),
        )
        val out = ArrayList<File>()
        dirs.forEach { d ->
            d.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { out.add(it) }
        }
        assertTrue("源码目录没扫到文件", out.size > 50)
        return out
    }

    /** DvTheme.kt 是令牌定义本身，扫尾规则对它豁免。 */
    private fun File.isTokenSource() = name == "DvTheme.kt"

    @Test
    fun noForbiddenBareFontSizes() {
        // 禁档：12 / 13 / 15（v4 §1）；小字号 9 / 10 / 9.5 只许走 DvType 令牌。
        val forbidden = Regex("""fontSize\s*=\s*(?:9|10|12|13|15)(?:\.0)?\.sp""")
        val offenders = kotlinSources()
            .filterNot { it.isTokenSource() }
            .flatMap { f ->
                f.readLines().withIndex()
                    .filter { forbidden.containsMatchIn(it.value) }
                    .map { "${f.name}:${it.index + 1}: ${it.value.trim()}" }
            }
        assertTrue("裸字号越档（禁 9/10/12/13/15，小字号走 DvType 令牌）：\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test
    fun bareFontSizesOutsideLadderAreAllowlisted() {
        // 无对应档位的裸字号只允许这几个（记录在批 2 报告里）：
        //   14.5 源列表行标题（CardTitle 14 与 Body 15 之间）
        //   18   投屏设备名大标题
        //   20   更新行版本号
        val allow = setOf("14.5", "18", "20")
        val bare = Regex("""fontSize\s*=\s*([0-9]+(?:\.[0-9]+)?)\.sp""")
        val offenders = kotlinSources()
            .filterNot { it.isTokenSource() }
            .flatMap { f ->
                f.readLines().withIndex().flatMap { (i, line) ->
                    bare.findAll(line).map { m ->
                        val v = m.groupValues[1].toDouble()
                        // 归一成比较用字符串：20.0 → "20"，14.5 → "14.5"
                        val vStr = if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
                        Triple("${f.name}:${i + 1}", vStr, line.trim())
                    }
                }
            }
            .filter { it.second !in allow }
            .map { "${it.first}: ${it.second} — ${it.third}" }
        assertTrue("裸字号不在档位也不在豁免名单：\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test
    fun noOffTierBareCornerRadii() {
        // 圆角四档 + Capsule 全部走 DvRadius 令牌；裸 dp 值一律红。
        // percent = 50 / 30 与 CircleShape 属圆形族（比例圆，非档位值），豁免。
        val bare = Regex("""RoundedCornerShape\(\s*[0-9]+(?:\.[0-9]+)?\.dp""")
        val offenders = kotlinSources()
            .filterNot { it.isTokenSource() }
            .flatMap { f ->
                f.readLines().withIndex()
                    .filter { bare.containsMatchIn(it.value) }
                    .map { "${f.name}:${it.index + 1}: ${it.value.trim()}" }
            }
        assertTrue("裸圆角值（四档+Capsule 走 DvRadius 令牌）：\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test
    fun radiusTokenValuesAreTheFourTiersPlusCapsule() {
        // 令牌定义本身也钉死：四档 + Capsule，数值跟核心。
        assertEquals(setOf(14f, 12f, 9f, 6f, 99f),
            setOf(DvRadius.Card.value, DvRadius.Poster.value, DvRadius.Control.value,
                DvRadius.Badge.value, DvRadius.Capsule.value))
    }
}