package com.example.livenotify

import com.example.livenotify.monitor.MonitorEngine
import com.example.livenotify.monitor.NotificationHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 常驻通知文案 / 渠道的纯函数规则。
 *
 * 起因是一次真机 BUG：onCreate 写死「正在检测 0 位主播 / 准备中…」且固定普通渠道，
 * 后续更新改投静默渠道后旧通知残留，通知栏永久卡在「0 位 / 准备中…」。
 * 这些规则把「文案不写死数量」「首轮前说『准备中』有期限」「渠道只有一个出口」锁住。
 */
class MonitorNotificationTest {

    @Test
    fun `标题按隐藏与暂停状态区分且带上真实数量`() {
        assertEquals("正在检测 6 位主播", NotificationHelper.monitorTitle(6, false, false))
        assertEquals("正在后台检测 6 位主播", NotificationHelper.monitorTitle(6, true, false))
        assertEquals("已暂停检测 · 6 位主播", NotificationHelper.monitorTitle(6, false, true))
        // 暂停优先于隐藏，避免开着隐藏时暂停被显示成「后台检测」
        assertEquals("已暂停检测 · 6 位主播", NotificationHelper.monitorTitle(6, true, true))
    }

    @Test
    fun `渠道选择只有隐藏状态一个出口`() {
        assertEquals(NotificationHelper.CHANNEL_MONITOR, NotificationHelper.monitorChannelId(false))
        assertEquals(
            NotificationHelper.CHANNEL_MONITOR_SILENT,
            NotificationHelper.monitorChannelId(true)
        )
    }

    @Test
    fun `还没跑第一轮时说准备中但带上真实数量`() {
        val text = NotificationHelper.monitorDetail(count = 6, lastTime = null)
        assertEquals("正在准备首次检测 · 共 6 位", text)
        // 关键回归：不再出现写死的「0 位」
        assertFalse(text.contains("0 位"))
    }

    @Test
    fun `首轮之后显示最近检测时间与数量`() {
        assertEquals(
            "最近检测 20:31:05 · 共 6 位",
            NotificationHelper.monitorDetail(count = 6, lastTime = "20:31:05")
        )
    }

    @Test
    fun `有异常时把异常数带上`() {
        assertEquals(
            "最近检测 20:31:05 · 共 6 位 · 2 项异常",
            NotificationHelper.monitorDetail(count = 6, lastTime = "20:31:05", errors = 2)
        )
    }

    @Test
    fun `没有关注时不写检测时间以外的东西`() {
        assertEquals("暂无关注", NotificationHelper.monitorDetail(count = 0, lastTime = null))
        assertEquals(
            "暂无关注，最近检测 20:31:05",
            NotificationHelper.monitorDetail(count = 0, lastTime = "20:31:05")
        )
    }

    @Test
    fun `跳过检测时说等待且带上最近检测时刻`() {
        assertEquals(
            "等待 Wi-Fi（当前不是 Wi-Fi） · 最近检测 20:31:05",
            NotificationHelper.monitorDetail(
                count = 6, lastTime = "20:31:05", skip = MonitorEngine.SkipReason.WIFI_ONLY
            )
        )
        assertEquals(
            "等待网络（无可用连接）",
            NotificationHelper.monitorDetail(
                count = 6, lastTime = null, skip = MonitorEngine.SkipReason.NO_NETWORK
            )
        )
    }

    @Test
    fun `标题变更通知的文案不说开播`() {
        // 主播本来就在播，只是换了标题；写成「开播了」会让用户以为刚上播
        val headline = NotificationHelper.titleChangeHeadline("某主播A")
        assertEquals("某主播A 换了标题", headline)
        assertFalse(headline.contains("开播"))
        assertFalse(headline.contains("正在直播"))

        val bigText = NotificationHelper.titleChangeBigText(
            platformName = "示例平台",
            newTitle = "今晚八点聊聊新版本",
            oldTitle = "随便聊聊天",
            roomUrl = "https://example.invalid/room/1"
        )
        // 展开正文要同时给出新标题和旧标题，用户才知道到底改了什么
        assertTrue(bigText.contains("今晚八点聊聊新版本"))
        assertTrue(bigText.contains("原标题：随便聊聊天"))
        assertTrue(bigText.contains("点击前往直播间"))
        assertFalse(bigText.contains("开播"))
    }

    @Test
    fun `没有通知权限时标题通知不发送`() {
        // 本模块单测跑在纯 JVM 上（不带 Robolectric，构造不出真实 Context），
        // 所以这里锁的是 notifyTitleChange 的入口闸：权限/渠道关着时直接返回 false，
        // 既不构造通知，也不该写 pendingNotify（那是开播提醒的补发队列）。
        assertFalse(
            NotificationHelper.titleNotifyAllowed(sessionSeed = 1_700_000_000L, canNotify = false)
        )
        assertTrue(
            NotificationHelper.titleNotifyAllowed(sessionSeed = 1_700_000_000L, canNotify = true)
        )
        // 种子缺失时同样不发：算不出 id，也撤不掉这条通知
        assertFalse(NotificationHelper.titleNotifyAllowed(sessionSeed = 0L, canNotify = true))
    }
}
