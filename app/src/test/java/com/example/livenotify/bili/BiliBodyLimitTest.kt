package com.example.livenotify.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BiliStatsApi 响应大小上限的纯函数回归测试（无 android.jar 网络实现依赖）。
 *
 * B07：getText/postText/getBytes 原来直接 body.string()/bytes()，无大小上限。
 * 现在先查 Content-Length，再流式计数，超限抛异常。这里锁死两个判定边界。
 * 统计接口给到 16MB（MAX_BODY_BYTES），比主监控 2MB 宽松。
 */
class BiliBodyLimitTest {

    @Test
    fun bodyLimitIsSixteenMiB() {
        assertEquals(16L * 1024 * 1024, BiliStatsApi.MAX_BODY_BYTES)
    }

    @Test
    fun unknownContentLengthIsNotTooLarge() {
        // Content-Length = -1 表示未知，不能当成超限
        assertFalse(BiliStatsApi.declaredTooLarge(-1L))
        assertFalse(BiliStatsApi.declaredTooLarge(0L))
    }

    @Test
    fun declaredLengthBoundary() {
        val max = BiliStatsApi.MAX_BODY_BYTES
        assertFalse(BiliStatsApi.declaredTooLarge(max))
        assertFalse(BiliStatsApi.declaredTooLarge(max - 1))
        assertTrue(BiliStatsApi.declaredTooLarge(max + 1))
    }

    @Test
    fun streamedTotalBoundary() {
        val max = BiliStatsApi.MAX_BODY_BYTES
        assertFalse(BiliStatsApi.totalTooLarge(max))
        assertTrue(BiliStatsApi.totalTooLarge(max + 1))
        // 用自定义上限也能正确判定（便于小数据测试）
        assertFalse(BiliStatsApi.totalTooLarge(8L, 8L))
        assertTrue(BiliStatsApi.totalTooLarge(9L, 8L))
    }
}
