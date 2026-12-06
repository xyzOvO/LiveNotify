package com.example.livenotify

import com.example.livenotify.monitor.PollSchedule
import com.example.livenotify.monitor.normalizeTitle
import com.example.livenotify.monitor.shouldAlertTitleChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 直播标题变更提醒的判定规则。
 *
 * 每条用例对应一类真实会遇到的情况：首轮基线、正常改标题、平台用零宽字符/空白做微调、
 * 下播后改预告标题、换场次、冷却。判定是纯函数，所以这些边界不用起模拟器就能锁住。
 *
 * 数据全部虚构，不放真实主播信息。
 */
class TitleChangeTest {

    /** 默认场景：一场已经提醒过的直播，标题从 A 改成 B，冷却已过 */
    private fun alert(
        previousTitle: String = "某主播A 的旧标题",
        newTitle: String = "某主播A 的新标题",
        wasLive: Boolean = true,
        confirmedLive: Boolean = true,
        sessionStable: Boolean = true,
        lastNotifiedAt: Long = 0L,
        now: Long = NOW,
        cooldownMin: Int = 5
    ): Boolean = shouldAlertTitleChange(
        previousTitle = previousTitle,
        newTitle = newTitle,
        wasLive = wasLive,
        confirmedLive = confirmedLive,
        sessionStable = sessionStable,
        lastNotifiedAt = lastNotifiedAt,
        now = now,
        cooldownMin = cooldownMin
    )

    @Test
    fun `第一次拿到标题只当基线不提醒`() {
        // 新关注的主播库里 title 还是空串：这条只能当基线，否则关注瞬间就会响一次
        assertFalse(alert(previousTitle = ""))
        // 全是空白同理，不能当成「标题被清空」再响一次
        assertFalse(alert(previousTitle = "   "))
    }

    @Test
    fun `直播中标题从 A 改成 B 要提醒`() {
        assertTrue(alert())
    }

    @Test
    fun `标题没变不提醒`() {
        assertFalse(alert(previousTitle = "某主播A 的标题", newTitle = "某主播A 的标题"))
    }

    @Test
    fun `仅空白差异不提醒`() {
        // 中文标题里全角空格、制表符、零宽字符都是「看起来一样」的微调
        assertFalse(alert(previousTitle = "今晚 八点 播", newTitle = "今晚　八点　播"))
        assertFalse(alert(previousTitle = "今晚八点播", newTitle = "今晚\u200B八点\uFEFF播"))
        assertFalse(alert(previousTitle = "今晚 八点 播", newTitle = "  今晚   八点  播  "))
    }

    @Test
    fun `新标题被清空不提醒`() {
        assertFalse(alert(newTitle = ""))
        assertFalse(alert(newTitle = "   "))
        // 只有零宽字符，归一化后长度为 0
        assertFalse(alert(newTitle = "\u200B\uFEFF"))
    }

    @Test
    fun `新标题只剩一个字符不提醒`() {
        // 平台自动改写常出现单字抖动，这种不该打扰用户
        assertFalse(alert(previousTitle = "今晚八点开播", newTitle = "播"))
    }

    @Test
    fun `换场次不提醒`() {
        // 换场次的标题变化由开播提醒负责，这里再响一次就是双响
        assertFalse(alert(sessionStable = false))
    }

    @Test
    fun `下播后改预告标题不提醒`() {
        // 没在播时改的是「预告标题」，不是直播标题变更
        assertFalse(alert(wasLive = false, confirmedLive = false))
        // 上一状态在播、本轮确认已下播：交给撤通知逻辑，不发新提醒
        assertFalse(alert(wasLive = true, confirmedLive = false))
    }

    @Test
    fun `还没确认在播时不提醒`() {
        // 上一状态没在播（本轮刚确认开播）：这一场应该由开播提醒负责
        assertFalse(alert(wasLive = false, confirmedLive = true))
    }

    @Test
    fun `冷却内第二次变更不提醒`() {
        val now = NOW
        assertFalse(
            alert(lastNotifiedAt = now - 4 * 60_000L, now = now, cooldownMin = 5)
        )
        // 刚推送完（同一轮内又比一次）也不该重复
        assertFalse(alert(lastNotifiedAt = now, now = now, cooldownMin = 5))
    }

    @Test
    fun `冷却外第二次变更要提醒`() {
        val now = NOW
        assertTrue(alert(lastNotifiedAt = now - 5 * 60_000L, now = now, cooldownMin = 5))
        // 冷却设为 0 等于不限
        assertTrue(alert(lastNotifiedAt = now, now = now, cooldownMin = 0))
    }

    @Test
    fun `冷却判定与开播提醒共用同一个实现`() {
        // 「系统时间被往回调」这类边界由 PollSchedule 单点决定，这里不重复断言它的结论，
        // 只锁住一件事：标题提醒没有自己另写一套冷却。同样参数下两边结论必须一致，
        // 将来 cooldownPassed 的语义怎么改，这里都跟着走，不会分叉成两套规则。
        val now = NOW
        val samples = listOf(
            0L,
            now,
            now - 4 * 60_000L,
            now - 5 * 60_000L,
            now - 60 * 60_000L,
            now + 3_600_000L
        )
        for (lastNotifiedAt in samples) {
            assertEquals(
                "lastNotifiedAt=$lastNotifiedAt 时冷却结论应与开播提醒一致",
                PollSchedule.cooldownPassed(lastNotifiedAt, now, 5),
                alert(lastNotifiedAt = lastNotifiedAt, now = now, cooldownMin = 5)
            )
        }
    }

    @Test
    fun `归一化会折叠空白并去掉零宽字符`() {
        assertEquals(
            "今晚 八点 播",
            normalizeTitle("  今晚\u200B　八点\t\uFEFF 播  ")
        )
        // 不换行空格（U+00A0）也算空白
        assertEquals("A B", normalizeTitle("A\u00A0\u00A0B"))
        assertEquals("", normalizeTitle("\u200B\u200C\u200D\uFEFF"))
    }

    private companion object {
        /** 固定「现在」，避免用例随时间漂移 */
        const val NOW = 1_800_000_000_000L
    }
}
