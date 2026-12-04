package com.dvplayer.ui.phone.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [runtimeLabel]：不足一分钟报秒，避免出现「0 分钟」。 */
class DurationTextTest {

    @Test
    fun `under one minute shows seconds`() {
        assertEquals("12 秒", runtimeLabel(12))
        assertEquals("59 秒", runtimeLabel(59))
        assertEquals("12 秒", runtimeLabel(12L))
    }

    @Test
    fun `one minute and above rounds to nearest minute`() {
        assertEquals("1 分钟", runtimeLabel(60))
        assertEquals("1 分钟", runtimeLabel(89))
        assertEquals("2 分钟", runtimeLabel(90))
        assertEquals("39 分钟", runtimeLabel(2_340))
    }

    @Test
    fun `hours skip the zero minutes part`() {
        assertEquals("1 小时", runtimeLabel(3_600))
        assertEquals("1 小时 30 分钟", runtimeLabel(5_400))
        assertEquals("2 小时 2 分钟", runtimeLabel(7_320))
    }

    @Test
    fun `non positive or missing duration has no label`() {
        assertNull(runtimeLabel(null))
        assertNull(runtimeLabel(0))
        assertNull(runtimeLabel(-5))
        assertNull(runtimeLabel(null as Int?))
    }
}
