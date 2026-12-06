package com.example.livenotify

import com.example.livenotify.ui.ResolveFailure
import com.example.livenotify.ui.resolveFailureMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 添加流程的三种解析失败文案。
 *
 * 以前「认不出平台」「号码里没有主播」「断网」都被报成「解析失败」，用户分不清该改输入还是该重试；
 * 这里把映射钉住，改文案时至少有测试提醒这是三句不同的话。
 */
class ResolveFailureMessageTest {

    @Test
    fun unknownPlatformTellsUserToPasteFullLink() {
        assertEquals(
            "没看出这是哪个平台，试试粘贴完整直播链接",
            resolveFailureMessage(ResolveFailure.UNKNOWN_PLATFORM)
        )
    }

    @Test
    fun noAnchorTellsUserToCheckInput() {
        assertEquals(
            "这个号码或链接里没找到主播，请检查是否输错",
            resolveFailureMessage(ResolveFailure.NO_ANCHOR)
        )
    }

    @Test
    fun networkFailureTellsUserToRetryLater() {
        assertEquals(
            "网络不通，稍后重试",
            resolveFailureMessage(ResolveFailure.NETWORK)
        )
    }

    /** 三句必须互不相同：混成一句就失去了拆分的意义 */
    @Test
    fun threeMessagesAreDistinctAndNonBlank() {
        val messages = ResolveFailure.values().map { resolveFailureMessage(it) }
        assertEquals(ResolveFailure.values().size, messages.toSet().size)
        assertTrue(messages.all { it.isNotBlank() })
    }
}
