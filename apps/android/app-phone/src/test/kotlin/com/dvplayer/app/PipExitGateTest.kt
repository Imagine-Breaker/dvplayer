package com.dvplayer.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PipExitGate] 单测：核心是「点小窗 × 关闭」要停播，而「点小窗回全屏」「按 Home 进后台」
 * 不能误伤。系统不保证 onStop / onResume / onPictureInPictureModeChanged 的先后，
 * 所以每种情形都覆盖不同的回调顺序。
 */
class PipExitGateTest {

    // —— 点 × 关小窗：必须停 ——

    @Test
    fun `pip exit followed by stop closes immediately`() {
        val gate = PipExitGate()
        // 退 PiP（点 × 或回全屏都会先走这里）
        assertTrue(gate.onPipExit(finishing = false))
        assertTrue(gate.pending)
        // 点 × 后系统把 Activity 送去后台：onStop 命中 → 立即停
        assertTrue(gate.onStop(finishing = false))
        assertFalse(gate.pending)
    }

    @Test
    fun `stop decision is idempotent - only the first one closes`() {
        val gate = PipExitGate()
        assertTrue(gate.onPipExit(finishing = false))
        assertTrue(gate.onStop(finishing = false))   // 第一次：停
        assertFalse(gate.onStop(finishing = false))  // 第二次：pending 已清，不重复停
    }

    @Test
    fun `grace elapsed while still backgrounded closes`() {
        val gate = PipExitGate()
        assertTrue(gate.onPipExit(finishing = false))
        // 宽限期到期、仍不在前台 → 点了 ×，兜底停
        assertTrue(gate.onGraceElapsed(inForeground = false))
        assertFalse(gate.pending)
    }

    // —— 点小窗回全屏：不能停 ——

    @Test
    fun `pip exit then resume keeps playing and cancels fallback`() {
        val gate = PipExitGate()
        assertTrue(gate.onPipExit(finishing = false))
        // 回全屏：onResume 撤销，继续播
        assertTrue(gate.onResume())
        assertFalse(gate.pending)
        // 之后即使宽限期到期触发，也不应再停
        assertFalse(gate.onGraceElapsed(inForeground = false))
    }

    @Test
    fun `resume before pip exit callback still keeps playing`() {
        val gate = PipExitGate()
        // 异常顺序：onResume 先到（此时还没退 PiP，pending 为 false）
        assertFalse(gate.onResume())
        // 退 PiP 回调后到
        assertTrue(gate.onPipExit(finishing = false))
        // 宽限期到期时 Activity 已在前台（回了全屏）→ 不停
        assertFalse(gate.onGraceElapsed(inForeground = true))
        assertFalse(gate.pending)
    }

    // —— 按 Home 进后台 / 进 PiP 续播：不能停（现状行为不变）——

    @Test
    fun `plain home without pip exit does not close`() {
        val gate = PipExitGate()
        // 没退 PiP（pending 从未置位）：按 Home 进后台，onStop 不停
        assertFalse(gate.onStop(finishing = false))
        assertFalse(gate.pending)
    }

    @Test
    fun `entering pip and stopping in pip keeps playing`() {
        val gate = PipExitGate()
        // 进 PiP 是 onPipExit(true) 分支，不走 onPipExit(false)；小窗里续播时进后台也不停
        assertFalse(gate.onStop(finishing = false))
    }

    // —— finish 退出路径：不重复判定（由 onDestroy 兜底释放）——

    @Test
    fun `finishing suppresses both pip exit and stop decisions`() {
        val gate = PipExitGate()
        assertFalse(gate.onPipExit(finishing = true))
        assertFalse(gate.pending)
        assertFalse(gate.onStop(finishing = true))
    }

    @Test
    fun `grace elapsed after resume-while-finishing does not close`() {
        val gate = PipExitGate()
        // 退出流程里退 PiP：不置 pending
        assertFalse(gate.onPipExit(finishing = true))
        assertFalse(gate.onGraceElapsed(inForeground = false))
    }
}