package com.example.livenotify

import com.example.livenotify.monitor.NetworkWake
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkWakeTest {
    private val now = 1_700_000_000L

    @Test
    fun `首次网络恢复且距上次检测够久则唤醒`() {
        assertTrue(
            NetworkWake.shouldWake(
                lastRunAt = now - 60_000L,
                lastWakeAt = 0L,
                now = now
            )
        )
    }

    @Test
    fun `距上次检测太近不唤醒`() {
        assertFalse(
            NetworkWake.shouldWake(
                lastRunAt = now - 5_000L, // 刚跑完 5 秒
                lastWakeAt = 0L,
                now = now
            )
        )
    }

    @Test
    fun `两次网络唤醒间隔不足冷却不唤醒`() {
        assertFalse(
            NetworkWake.shouldWake(
                lastRunAt = now - 120_000L, // 距检测够久
                lastWakeAt = now - 10_000L, // 但距上次唤醒才 10 秒
                now = now
            )
        )
    }

    @Test
    fun `冷却过后再次唤醒`() {
        assertTrue(
            NetworkWake.shouldWake(
                lastRunAt = now - 120_000L,
                lastWakeAt = now - NetworkWake.WAKE_COOLDOWN_MS, // 刚好到冷却
                now = now
            )
        )
    }

    @Test
    fun `时间回拨按允许唤醒处理`() {
        // 系统时间被往回调，差值变负——不能把用户永久卡在冷却里
        assertTrue(
            NetworkWake.shouldWake(
                lastRunAt = now + 100_000L,
                lastWakeAt = now + 100_000L,
                now = now
            )
        )
    }

    @Test
    fun `从未检测过允许唤醒`() {
        assertTrue(NetworkWake.shouldWake(lastRunAt = 0L, lastWakeAt = 0L, now = now))
    }

    // ---- 轮询循环是否跳过等待（lastAttemptAt 方案，B01 回归）----

    @Test
    fun `唤醒晚于上一轮尝试则跳过等待立即补跑`() {
        // 网络恢复发生在上一轮开始之后（含检测途中）：这次唤醒还没被消费
        assertTrue(
            NetworkWake.shouldSkipWait(
                lastWakeAt = now - 3_000L,
                lastAttemptAt = now - 10_000L
            )
        )
    }

    @Test
    fun `唤醒已被上一轮尝试消费则不再跳过等待`() {
        // B01 回归：skip 分支也推进 lastAttemptAt，唤醒落在它之前 → 按正常 delay 等待，
        // 不再退化成每轮都无 delay 的快循环（不会反复刷 DB / 通知 / widget）
        assertFalse(
            NetworkWake.shouldSkipWait(
                lastWakeAt = now - 10_000L,
                lastAttemptAt = now - 3_000L
            )
        )
        // 同一时刻也算已消费（严格大于才算未消费）
        assertFalse(NetworkWake.shouldSkipWait(lastWakeAt = now, lastAttemptAt = now))
    }

    @Test
    fun `唤醒时刻远大于上一轮尝试时不跳过等待`() {
        // 系统时间被前拨：lastWakeAt 用新时钟、lastAttemptAt 还是旧时钟，差值远超一个周期。
        // 若照「有未消费的唤醒」处理会变成没有 delay 的快循环（反复刷 DB / 通知 / widget）
        assertFalse(
            NetworkWake.shouldSkipWait(
                lastWakeAt = now + 120_000L,
                lastAttemptAt = now
            )
        )
        // 恰好 60 秒仍在允许范围内；再大 1 毫秒就越界
        assertTrue(
            NetworkWake.shouldSkipWait(
                lastWakeAt = now + NetworkWake.MAX_WAKE_LEAD_MS,
                lastAttemptAt = now
            )
        )
        assertFalse(
            NetworkWake.shouldSkipWait(
                lastWakeAt = now + NetworkWake.MAX_WAKE_LEAD_MS + 1L,
                lastAttemptAt = now
            )
        )
    }

    @Test
    fun `从未网络唤醒不跳过等待`() {
        assertFalse(NetworkWake.shouldSkipWait(lastWakeAt = 0L, lastAttemptAt = 0L))
        assertFalse(NetworkWake.shouldSkipWait(lastWakeAt = 0L, lastAttemptAt = now))
    }

    @Test
    fun `时间回拨导致唤醒时刻变小不跳过等待`() {
        // 与 shouldWake 的「回拨按允许唤醒」口径不同：这里回拨成更小值只会不跳过等待，
        // 交给正常 delay 兜底，不会把用户卡在「立刻重跑」里
        assertFalse(
            NetworkWake.shouldSkipWait(
                lastWakeAt = now - 100_000L,
                lastAttemptAt = now
            )
        )
    }
}
