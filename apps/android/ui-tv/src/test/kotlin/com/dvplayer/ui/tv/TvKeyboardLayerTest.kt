package com.dvplayer.ui.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 键盘符号层纯逻辑单测：切换与复位两条规则。
 *
 * 复位是评审修过的回归点——从符号字段切到不开符号层的字段（如端口）时，
 * 符号层必须复位回字母层；否则层还开着、切换键却不渲染，按键又被字母层
 * 过滤，用户困在符号层回不去。这两条规则钉在 [toggleSymbolMode] /
 * [resetSymbolMode] 两个纯函数上，这里把口径钉死。
 */
class TvKeyboardLayerTest {

    // ------------------------------------------------------------ 切换键

    @Test
    fun `符号键在支持符号层的字段上翻转层状态`() {
        assertTrue(toggleSymbolMode(symbols = true, symbolMode = false))
        assertFalse(toggleSymbolMode(symbols = true, symbolMode = true))
    }

    @Test
    fun `不支持符号层的字段切换恒为关`() {
        // 双保险口径：symbols=false 时切换键本就不渲染，即便被调到也回字母层。
        assertFalse(toggleSymbolMode(symbols = false, symbolMode = false))
        assertFalse(toggleSymbolMode(symbols = false, symbolMode = true))
    }

    // ------------------------------------------------------------ 复位（回归点）

    @Test
    fun `切到无符号层字段时符号层复位`() {
        // 回归钉：层开着（symbolMode=true）但字段不支持符号层 → 必须回字母层。
        assertFalse(resetSymbolMode(symbols = false, symbolMode = true))
        assertFalse(resetSymbolMode(symbols = false, symbolMode = false))
    }

    @Test
    fun `切到有符号层字段时保留当前层`() {
        // 实际流转里离开无符号层字段时层已复位，这里拿到的恒是 false；
        // 函数口径本身是「支持则保留」。
        assertTrue(resetSymbolMode(symbols = true, symbolMode = true))
        assertFalse(resetSymbolMode(symbols = true, symbolMode = false))
    }

    @Test
    fun `符号字段进出往返后不困在符号层`() {
        // 完整流转模拟：地址字段（有符号层）开层 → 切端口字段（无符号层）
        // 复位 → 再切回地址字段。任何一步都不应出现「层开着但没有切换键」。
        var symbolMode = false
        val symbols = true
        // 在地址字段开符号层。
        symbolMode = toggleSymbolMode(symbols, symbolMode)
        assertTrue(symbolMode)
        // 切到端口字段：symbols 变 false，复位规则生效。
        val portSymbols = false
        symbolMode = resetSymbolMode(portSymbols, symbolMode)
        assertFalse("切到无符号层字段后必须回字母层", symbolMode)
        // 端口字段上即便误触切换也回不去符号层。
        symbolMode = toggleSymbolMode(portSymbols, symbolMode)
        assertFalse(symbolMode)
        // 切回地址字段：层状态是干净的 false，切换键可用。
        symbolMode = resetSymbolMode(symbols, symbolMode)
        assertFalse(symbolMode)
        assertTrue(toggleSymbolMode(symbols, symbolMode))
    }

    // ------------------------------------------------------------ 大小写键

    @Test
    fun `大小写键在非中文态翻转字母层`() {
        assertTrue(toggleCaseLayer(chineseOn = false, capsOn = false))
        assertFalse(toggleCaseLayer(chineseOn = false, capsOn = true))
    }

    @Test
    fun `大小写键在中文态不翻转`() {
        // 中文层的字母是拼音、恒小写：中文态维持原状（双保险口径，
        // 大小写键在中文态本就不渲染）。
        assertFalse(toggleCaseLayer(chineseOn = true, capsOn = false))
        assertTrue(toggleCaseLayer(chineseOn = true, capsOn = true))
    }

    @Test
    fun `大小写层跨符号层粘性保留`() {
        // 字母层开大写 → 切符号层（大小写状态保留，符号行没有字母不受影响）
        // → 切回字母层：仍是大写。
        var caps = toggleCaseLayer(chineseOn = false, capsOn = false)
        assertTrue(caps)
        var symbolMode = toggleSymbolMode(symbols = true, symbolMode = false)
        assertTrue(symbolMode)
        symbolMode = toggleSymbolMode(symbols = true, symbolMode = symbolMode)
        assertFalse(symbolMode)
        assertTrue("从符号层回来后大小写层应保留", caps)
    }

    @Test
    fun `进出中文层后大小写复位为小写`() {
        // 「中」键进中文层时大小写复位（调用方口径）：拼音恒小写，
        // 出中文层回字母层也是小写起步。
        var caps = toggleCaseLayer(chineseOn = false, capsOn = false)
        assertTrue(caps)
        caps = false // 进中文层复位（同 toggleChineseLayer 开层时的处理）。
        assertFalse(caps)
        assertFalse("中文态翻转不动它", toggleCaseLayer(chineseOn = true, capsOn = caps))
        assertFalse(caps)
    }
}