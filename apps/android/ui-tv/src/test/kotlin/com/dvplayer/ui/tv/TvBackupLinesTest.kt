package com.dvplayer.ui.tv

import com.dvplayer.data.SourceAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 备用线路纯逻辑的单测：草稿还原、逐条校验、保存语义（去空行 / 去与主
 * 线路重复 / 去重 / 默认端口）、移动与别名保留。
 *
 * 保存语义与手机侧 AddSourceSheet 同口径（docs/M2-ANDROID.md §7.9.10），
 * 这里钉住的就是「TV 与手机写出同一份 base/lines」的约定；文案或规则变了
 * 要先对齐手机侧再改这里。
 */
class TvBackupLinesTest {

    private fun draft(address: String, name: String = "") = TvLineDraft("ln-test", address, name)

    // ------------------------------------------------------------ 草稿还原

    @Test
    fun `已保存线路还原时剥掉默认 http 协议`() {
        assertEquals("10.0.0.5:8005", tvLineDraftOf("http://10.0.0.5:8005").address)
        assertEquals("media.example.com", tvLineDraftOf("http://media.example.com").address)
        // 无端口的也还原成纯主机。
        assertEquals("192.168.1.10", tvLineDraftOf("http://192.168.1.10").address)
    }

    @Test
    fun `非 http 协议整段保留，拼回时不丢`() {
        assertEquals("https://media.example.com", tvLineDraftOf("https://media.example.com").address)
        assertEquals(
            "https://media.example.com:8443",
            tvLineDraftOf("https://media.example.com:8443").address,
        )
    }

    @Test
    fun `解析不了的行原样保留交给校验拦截`() {
        // 老配置或手滑写进去的怪地址：不静默丢，留在地址栏里标红。
        assertEquals("ftp://x.example.com", tvLineDraftOf("ftp://x.example.com").address)
        assertTrue(tvLineErrors(listOf(tvLineDraftOf("ftp://x.example.com"))).single() != null)
    }

    @Test
    fun `还原出的草稿 id 互不重复`() {
        val ids = (1..20).map { tvLineDraftOf("http://10.0.0.$it").id }.toSet()
        assertEquals(20, ids.size)
    }

    // ------------------------------------------------------------ 保存语义（与手机侧同口径）

    @Test
    fun `保存时拼回完整 URL 且编辑不补默认端口`() {
        val lines = listOf(draft("10.0.0.5"), draft("10.0.0.6:8005"))
        // 编辑（fallbackPort = null）：留空端口不补，免得把老配置改掉。
        assertEquals(
            listOf("http://10.0.0.5", "http://10.0.0.6:8005"),
            tvLineUrls(lines, base = "http://192.168.1.10:8096", fallbackPort = null),
        )
    }

    @Test
    fun `新建时留空端口补该类型默认端口`() {
        val lines = listOf(draft("10.0.0.5"), draft("10.0.0.6"))
        // Emby 8096 / FnOS 8005：与手机侧同一份 defaultPort。
        assertEquals(
            listOf("http://10.0.0.5:8096", "http://10.0.0.6:8096"),
            tvLineUrls(lines, base = "http://192.168.1.10:8096", fallbackPort = SourceAddress.defaultPort("emby")),
        )
        assertEquals(
            listOf("http://10.0.0.5:8005", "http://10.0.0.6:8005"),
            tvLineUrls(lines, base = "http://192.168.1.10:8005", fallbackPort = SourceAddress.defaultPort("fnos")),
        )
    }

    @Test
    fun `地址里显式写的端口优先于默认端口`() {
        val lines = listOf(draft("10.0.0.5:9000"))
        assertEquals(
            listOf("http://10.0.0.5:9000"),
            tvLineUrls(lines, base = "http://192.168.1.10:8096", fallbackPort = 8096),
        )
    }

    @Test
    fun `空行被丢掉且不拦保存`() {
        // 空行校验返回 null（同手机侧 canSubmit），保存时剔掉。
        val lines = listOf(draft(""), draft("   "), draft("10.0.0.5"))
        assertNull(tvLineErrors(lines)[0])
        assertNull(tvLineErrors(lines)[1])
        assertEquals(
            listOf("http://10.0.0.5"),
            tvLineUrls(lines, base = "http://192.168.1.10:8096", fallbackPort = null),
        )
    }

    @Test
    fun `与主线路重复的线路被去掉`() {
        val lines = listOf(draft("192.168.1.10:8096"), draft("10.0.0.5"))
        assertEquals(
            listOf("http://10.0.0.5"),
            tvLineUrls(lines, base = "http://192.168.1.10:8096", fallbackPort = null),
        )
        // 协议写法不同但拼回后同一条 URL 也算重复。
        assertEquals(
            emptyList<String>(),
            tvLineUrls(listOf(draft("http://192.168.1.10:8096")), base = "http://192.168.1.10:8096", fallbackPort = null),
        )
    }

    @Test
    fun `互相重复的线路去重且保留顺序`() {
        val lines = listOf(draft("10.0.0.5:8005"), draft("10.0.0.6"), draft("10.0.0.5:8005"))
        assertEquals(
            listOf("http://10.0.0.5:8005", "http://10.0.0.6"),
            tvLineUrls(lines, base = "http://192.168.1.10:8096", fallbackPort = null),
        )
    }

    @Test
    fun `已保存线路原样编辑再保存不漂移`() {
        // 回显 → 不改 → 保存：URL 必须逐字一致（编辑不补端口、协议不丢）。
        val saved = listOf(
            "http://10.0.0.5:8005",
            "https://media.example.com",
            "http://media.example.com:8096",
        )
        val drafts = saved.map { tvLineDraftOf(it) }
        assertEquals(
            saved,
            tvLineUrls(drafts, base = "http://192.168.1.10:8096", fallbackPort = null),
        )
    }

    // ------------------------------------------------------------ 逐条校验

    @Test
    fun `合法地址逐条通过校验`() {
        val lines = listOf(draft("10.0.0.5"), draft("10.0.0.5:8005"), draft("https://a.example.com:8443"))
        assertEquals(listOf<String?>(null, null, null), tvLineErrors(lines))
    }

    @Test
    fun `非法地址就地报同一套文案`() {
        // 与手机侧同一份 SourceAddress.validate：端口超范围由地址解析报出。
        assertTrue(tvLineErrors(listOf(draft("10.0.0.5:99999"))).single()!!.contains("地址格式不对"))
        assertTrue(tvLineErrors(listOf(draft("ftp://x"))).single()!!.contains("只支持 http / https"))
        assertTrue(tvLineErrors(listOf(draft("999.1.1.1"))).single()!!.contains("地址格式不对"))
    }

    // ------------------------------------------------------------ 移动

    @Test
    fun `移动按目标位置插入`() {
        assertEquals(listOf("b", "a", "c"), tvMoveItem(listOf("a", "b", "c"), 0, 1))
        assertEquals(listOf("a", "c", "b"), tvMoveItem(listOf("a", "b", "c"), 1, 2))
        assertEquals(listOf("c", "a", "b"), tvMoveItem(listOf("a", "b", "c"), 2, 0))
    }

    @Test
    fun `越界或原位移动返回原表`() {
        val list = listOf("a", "b")
        assertEquals(list, tvMoveItem(list, 0, 0))
        assertEquals(list, tvMoveItem(list, -1, 0))
        assertEquals(list, tvMoveItem(list, 0, 2))
        assertEquals(list, tvMoveItem(list, 2, 1))
    }

    // ------------------------------------------------------------ 别名（lineNames，与手机侧同构）

    @Test
    fun `别名以 URL 为键：空的不写、trim 后写、与主线路同 URL 的不写`() {
        val lines = listOf(
            draft("10.0.0.5", "  客厅  "),
            draft("10.0.0.6", "   "),
            draft("192.168.1.10:8096", "和主线路重复"),
        )
        // 空别名不写（核心给默认名）；与主线路同 URL 的不写；键是拼回后的 URL
        // （新建补默认端口，同 tvLineUrls 口径）。
        assertEquals(
            mapOf("http://10.0.0.5:8096" to "客厅"),
            tvLineNames("", lines, "http://192.168.1.10:8096", SourceAddress.defaultPort("emby")),
        )
    }

    @Test
    fun `主线路别名按 mainLineName 写、键是 base`() {
        val names = tvLineNames(
            "客厅主线路",
            listOf(draft("10.0.0.5", "书房")),
            "http://192.168.1.10:8096",
            null,
        )
        assertEquals("客厅主线路", names["http://192.168.1.10:8096"])
        assertEquals("书房", names["http://10.0.0.5"])
    }

    @Test
    fun `地址变化时别名跟着草稿到新 URL`() {
        // 回显 → 改地址 → 保存：别名始终键在当前草稿 URL 上，不错位
        //（同手机侧「别名挂在草稿上、保存时重新键控」的口径）。
        val renamed = tvLineDraftOf("http://10.0.0.5:8005", "书房").copy(address = "10.0.0.9:8005")
        assertEquals(
            mapOf("http://10.0.0.9:8005" to "书房"),
            tvLineNames("", listOf(renamed), "http://192.168.1.10:8096", null),
        )
    }

    @Test
    fun `旧别名按 URL 保留被删丢弃的 round-trip 由种子加重建继承`() {
        // 旧 tvKeepLineNames 的语义：按 URL 保留、被删丢弃。现在由「编辑时
        // 草稿以旧别名种子 + 保存时重建」（同手机侧 buildMap）继承。
        val initialLines = listOf("http://10.0.0.5:8005", "http://10.0.0.6:8005")
        val initialNames = mapOf(
            "http://192.168.1.10:8096" to "客厅",
            "http://10.0.0.5:8005" to "书房",
            "http://10.0.0.6:8005" to "卧室",
        )
        val drafts = initialLines.map { tvLineDraftOf(it, initialNames[it].orEmpty()) }
        // 原样编辑：旧别名全部保留（含主线路别名按 base 重新键控）。
        assertEquals(initialNames, tvLineNames("客厅", drafts, "http://192.168.1.10:8096", null))
        // 删一条：它的别名跟着丢弃。
        assertEquals(
            mapOf(
                "http://192.168.1.10:8096" to "客厅",
                "http://10.0.0.5:8005" to "书房",
            ),
            tvLineNames("客厅", drafts.take(1), "http://192.168.1.10:8096", null),
        )
    }

    @Test
    fun `tvLineDraftOf 保留别名，默认空`() {
        assertEquals("书房", tvLineDraftOf("http://10.0.0.5", "书房").name)
        assertEquals("", tvLineDraftOf("http://10.0.0.5").name)
    }

    // ------------------------------------------------------------ 摘要卡预览

    @Test
    fun `摘要卡预览取前两条已填地址`() {
        val lines = listOf(
            draft("10.0.0.5:8005"),
            draft(""),
            draft("10.0.0.6"),
            draft("10.0.0.7"),
        )
        // 空行不进预览；超过两条由 UI 加「…」。
        assertEquals("10.0.0.5:8005 · 10.0.0.6", tvLinesPreview(lines))
        assertEquals("", tvLinesPreview(listOf(draft(""), draft("  "))))
        // 别名优先、无别名显示地址（同手机侧 name.ifBlank { host:port }）。
        assertEquals(
            "书房 · 10.0.0.6",
            tvLinesPreview(listOf(draft("10.0.0.5:8005", "书房"), draft("10.0.0.6"))),
        )
    }

    // ------------------------------------------------------------ 与手机侧的类型口径

    @Test
    fun `TV 可编辑线路的类型与核心 supportsLines 一致`() {
        // TV 的非本地类型（fnos / emby / jellyfin / plex）都参与多线路；
        // 手机侧 Plex 线路由登录带出不给编辑，TV 是手填地址，同样可编辑。
        assertTrue(SourceAddress.supportsLines("fnos"))
        assertTrue(SourceAddress.supportsLines("emby"))
        assertTrue(SourceAddress.supportsLines("jellyfin"))
        assertTrue(SourceAddress.supportsLines("plex"))
        assertTrue(!SourceAddress.supportsLines("local"))
        assertTrue(!SourceAddress.supportsLines("strm"))
    }
}