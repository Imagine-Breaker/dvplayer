package com.dvplayer.ui.phone.ui

import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [FixedMaskVisualTransformation]：网盘 Cookie 这类长凭据的固定遮罩。
 *
 * 关键口径：只要非空就显示同一段固定圆点，不随实际长度打点、也不暴露字符数；
 * 空值保持空白。偏移映射做保守钳制，不越界。
 */
class FixedMaskVisualTransformationTest {

    private val transformation = FixedMaskVisualTransformation()

    @Test
    fun `empty input stays empty so the field shows its placeholder`() {
        val transformed = transformation.filter(AnnotatedString(""))
        assertEquals("", transformed.text.text)
        // 空值时偏移恒等。
        assertEquals(0, transformed.offsetMapping.originalToTransformed(0))
        assertEquals(0, transformed.offsetMapping.transformedToOriginal(0))
    }

    @Test
    fun `non empty input is replaced by a fixed dot mask`() {
        val transformed = transformation.filter(AnnotatedString("UID=123; CID=abc; SEID=xyz"))
        val displayed = transformed.text.text
        assertTrue("遮罩应全部是圆点", displayed.isNotEmpty() && displayed.all { it == '•' })
        // 固定 12 个圆点，与实际值长度无关。
        assertEquals(12, displayed.length)
    }

    @Test
    fun `mask does not leak the actual length`() {
        val short = transformation.filter(AnnotatedString("abc"))
        val long = transformation.filter(AnnotatedString("a".repeat(5_000)))
        // 长短两个值显示完全一致的遮罩，不打完整长度、不泄字符数。
        assertEquals(short.text.text, long.text.text)
        assertEquals(short.text.length, long.text.length)
    }

    @Test
    fun `offset mapping is clamped and never out of bounds`() {
        val logical = 300
        val transformed = transformation.filter(AnnotatedString("a".repeat(logical)))
        val mapping = transformed.offsetMapping
        // 原文偏移贴回遮罩可视范围；反向偏移钳在原文范围内，都不越界。
        for (offset in intArrayOf(-5, 0, 7, 50, 1_000)) {
            val forward = mapping.originalToTransformed(offset)
            val backward = mapping.transformedToOriginal(offset)
            assertTrue(forward in 0..transformed.text.length)
            assertTrue(backward in 0..logical)
        }
    }
}