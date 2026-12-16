package com.dvplayer.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 键盘中文输入层纯逻辑单测：词典解析、候选生成与排序、分页、键位口径。
 *
 * 组合层（[TvKeyboard]）只做接线，所有可钉的口径都在这里：
 * - 候选顺序：全等词条 > 前缀词条 > 全等音节单字 > 前缀音节单字；
 * - 键位路由：退格先删缓冲、空格 / 数字 / 确认先落第一候选、中文层与符号层互斥、
 *   字段切换复位（同符号层复位的回归口径）。
 */
class TvPinyinInputTest {

    // ------------------------------------------------------------ 内置词典

    @Test
    fun `内置词典解析出词条与单字表`() {
        val index = PinyinIndex.BUILTIN
        assertTrue("词条表不能为空", index.words.isNotEmpty())
        assertTrue("单字表不能为空", index.singleChars.isNotEmpty())
        assertTrue("战狼词条要在", index.words.any { it.pinyin == "zhanlang" && it.hanzi == "战狼" })
        assertTrue("张字要在 zhang 音节里", index.singleChars.getValue("zhang").contains("张"))
    }

    @Test
    fun `解析器容错坏行`() {
        val index = PinyinDictionaryParser.parse(
            """
            ## 词
            zhanlang 战狼
            BAD 行
            1234 数字头
            ## 单字
            zhang 张章
            """.trimIndent(),
        )
        assertEquals(1, index.words.size)
        assertEquals("张章", index.singleChars["zhang"])
    }

    @Test
    fun `v 输入能出 ü 音节单字`() {
        val index = PinyinIndex.BUILTIN
        assertTrue(pinyinCandidates("nv", index).contains("女"))
        assertTrue(pinyinCandidates("lv", index).contains("绿"))
        assertTrue(pinyinCandidates("nve", index).contains("虐"))
        assertTrue(pinyinCandidates("lve", index).contains("略"))
    }

    // ------------------------------------------------------------ 候选生成与排序

    @Test
    fun `空前缀没有候选`() {
        assertTrue(pinyinCandidates("", PinyinIndex.BUILTIN).isEmpty())
        assertTrue(pinyinCandidates("   ", PinyinIndex.BUILTIN).isEmpty())
    }

    @Test
    fun `全等拼音的词条排最前`() {
        val candidates = pinyinCandidates("zhanlang", PinyinIndex.BUILTIN)
        assertEquals("战狼", candidates.first())
    }

    @Test
    fun `前缀命中整词优先于单字`() {
        // 「zhanl」只有「战狼」命中，整词排最前；「zhan」的单字兜底也要在。
        assertEquals("战狼", pinyinCandidates("zhanl", PinyinIndex.BUILTIN).first())
        val candidates = pinyinCandidates("zhan", PinyinIndex.BUILTIN)
        assertTrue("整词要在单字之前", candidates.indexOf("战狼") < candidates.indexOf("战"))
        assertTrue("单字兜底也要在", candidates.contains("展") && candidates.contains("蘸"))
    }

    @Test
    fun `排序口径用最小词典钉死`() {
        val index = PinyinDictionaryParser.parse(
            """
            ## 词
            ji 基
            jiqi 机器
            ## 单字
            ji 几
            jian 见
            """.trimIndent(),
        )
        // 全等词条「基」> 前缀词条「机器」> 全等音节单字「几」> 前缀音节单字「见」。
        assertEquals(listOf("基", "机器", "几", "见"), pinyinCandidates("ji", index))
    }

    @Test
    fun `候选有总量上限且去重`() {
        val candidates = pinyinCandidates("a", PinyinIndex.BUILTIN)
        assertTrue("候选不能超过上限", candidates.size <= PINYIN_CANDIDATE_LIMIT)
        assertEquals("候选不能重复", candidates.size, candidates.distinct().size)
    }

    @Test
    fun `候选数量与上限自定`() {
        // 短前缀「a」在内置词典里候选很多，limit 参数能截断。
        val many = pinyinCandidates("a", PinyinIndex.BUILTIN)
        assertTrue("短前缀候选应当多于上限样例", many.size > 5)
        assertEquals(5, pinyinCandidates("a", PinyinIndex.BUILTIN, limit = 5).size)
    }

    // ------------------------------------------------------------ 分页

    @Test
    fun `页数计算`() {
        assertEquals(1, candidatePageCount(0))
        assertEquals(1, candidatePageCount(8))
        assertEquals(2, candidatePageCount(9))
        assertEquals(2, candidatePageCount(16))
        assertEquals(3, candidatePageCount(17))
    }

    @Test
    fun `分页切片与越界夹取`() {
        val items = (1..20).map { "c$it" }
        assertEquals(listOf("c1", "c2", "c3", "c4", "c5", "c6", "c7", "c8"), candidatePage(items, 0))
        assertEquals(listOf("c17", "c18", "c19", "c20"), candidatePage(items, 2))
        // 越界页码夹到最后一页，不返回空行（候选变少时不闪空）。
        assertEquals(listOf("c17", "c18", "c19", "c20"), candidatePage(items, 99))
        // 负页码夹到第一页（实际流转不会出现，口径钉死即可）。
        assertEquals(listOf("c1", "c2", "c3", "c4", "c5", "c6", "c7", "c8"), candidatePage(items, -1))
        assertEquals(emptyList<String>(), candidatePage(emptyList(), 0))
    }

    // ------------------------------------------------------------ 键位口径

    @Test
    fun `退格只在中文层且有缓冲时删缓冲`() {
        assertTrue(backspaceHitsBuffer(chineseOn = true, bufferNotEmpty = true))
        assertFalse("中文层但缓冲空：删目标文本", backspaceHitsBuffer(chineseOn = true, bufferNotEmpty = false))
        assertFalse("英文层：永远删目标文本", backspaceHitsBuffer(chineseOn = false, bufferNotEmpty = true))
    }

    @Test
    fun `空格数字确认键的待上屏判定`() {
        assertTrue(pendingCommit(chineseOn = true, bufferNotEmpty = true))
        assertFalse(pendingCommit(chineseOn = true, bufferNotEmpty = false))
        assertFalse(pendingCommit(chineseOn = false, bufferNotEmpty = true))
    }

    @Test
    fun `字母键只在中文层进缓冲`() {
        assertTrue(isPinyinLetter(chineseOn = true, key = "z"))
        assertFalse("数字直入目标文本", isPinyinLetter(chineseOn = true, key = "2"))
        assertFalse("英文层字母不进缓冲", isPinyinLetter(chineseOn = false, key = "z"))
        assertFalse("多字符串不进缓冲", isPinyinLetter(chineseOn = true, key = "⌫"))
    }

    @Test
    fun `中文层下大写字母也进缓冲`() {
        // 双保险口径：大小写层若漏进中文层（状态未复位的边界），大写字母
        // 也按拼音处理（缓冲落小写），不让它绕过拼音直入目标文本。
        assertTrue(isPinyinLetter(chineseOn = true, key = "A"))
        assertTrue(isPinyinLetter(chineseOn = true, key = "Z"))
        assertFalse(isPinyinLetter(chineseOn = false, key = "A"))
    }

    @Test
    fun `中键切换与符号层互斥`() {
        // 开中文：中文层开、符号层必关。
        assertEquals(true to false, toggleChineseLayer(chinese = true, chineseOn = false, symbolOn = true))
        // 关中文：回原符号层状态。
        assertEquals(false to true, toggleChineseLayer(chinese = true, chineseOn = true, symbolOn = true))
        assertEquals(false to false, toggleChineseLayer(chinese = true, chineseOn = true, symbolOn = false))
        // 字段不支持中文层：恒为关（双保险）。
        assertEquals(false to false, toggleChineseLayer(chinese = false, chineseOn = false, symbolOn = false))
        assertEquals(false to true, toggleChineseLayer(chinese = false, chineseOn = true, symbolOn = true))
    }

    @Test
    fun `符号键在中文层上直接切符号层`() {
        // 中文层开着按符号键：切到符号层（调用方同关中文层）。
        assertTrue(toggleSymbolLayer(symbols = true, symbolMode = false, chineseOn = true))
        // 中文层关着：沿用 toggleSymbolMode 原语义。
        assertTrue(toggleSymbolLayer(symbols = true, symbolMode = false, chineseOn = false))
        assertFalse(toggleSymbolLayer(symbols = true, symbolMode = true, chineseOn = false))
        assertFalse("不支持符号层恒为关", toggleSymbolLayer(symbols = false, symbolMode = false, chineseOn = true))
    }

    @Test
    fun `切到无中文层字段时中文层复位`() {
        // 回归口径同符号层：层开着但字段不支持 → 必须回英文层。
        assertFalse(resetChineseMode(chinese = false, chineseOn = true))
        assertFalse(resetChineseMode(chinese = false, chineseOn = false))
        // 支持时保留当前层。
        assertTrue(resetChineseMode(chinese = true, chineseOn = true))
        assertFalse(resetChineseMode(chinese = true, chineseOn = false))
    }

    @Test
    fun `名称字段进出往返后不困在中文层`() {
        // 完整流转模拟：名称字段（有中文层）开层 → 切地址字段（无中文层）
        // 复位 → 再切回名称字段，中文层切换键始终可用。
        var chineseMode = false
        val nameChinese = true
        chineseMode = toggleChineseLayer(nameChinese, chineseMode, symbolOn = false).first
        assertTrue(chineseMode)
        val hostChinese = false
        chineseMode = resetChineseMode(hostChinese, chineseMode)
        assertFalse("切到无中文层字段后必须回英文层", chineseMode)
        chineseMode = resetChineseMode(nameChinese, chineseMode)
        assertFalse(chineseMode)
        assertTrue(toggleChineseLayer(nameChinese, chineseMode, symbolOn = false).first)
    }
}
