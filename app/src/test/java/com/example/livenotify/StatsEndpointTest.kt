package com.example.livenotify.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 线路常量与拼接口径的回归测试。
 *
 * 原来的断言锁的是 danmakus 主备域；数据源停服后改为 B 站官方两个域，
 * 这里锁死「只有官方域」「路径直接拼接」「页脚标签是中文」三条，别的 agent 依赖这套契约。
 */
class StatsEndpointTest {

    @Test
    fun originsAreExactlyTheTwoOfficialHosts() {
        assertEquals(
            listOf("https://api.bilibili.com", "https://api.live.bilibili.com"),
            StatsEndpoint.ORIGINS
        )
        assertEquals(2, StatsEndpoint.ORIGINS.size)
        assertEquals(StatsEndpoint.API, StatsEndpoint.ORIGINS[0])
        assertEquals(StatsEndpoint.LIVE_API, StatsEndpoint.ORIGINS[1])
    }

    @Test
    fun orderedAlwaysReturnsOfficialOrigins() {
        // preferred 只是旧签名的兼容参数：官方接口没有备用节点，传什么都不会改变顺序
        assertEquals(StatsEndpoint.ORIGINS, StatsEndpoint.ordered())
        assertEquals(StatsEndpoint.ORIGINS, StatsEndpoint.ordered(null))
        assertEquals(StatsEndpoint.ORIGINS, StatsEndpoint.ordered(StatsEndpoint.LIVE_API))
        assertEquals(StatsEndpoint.ORIGINS, StatsEndpoint.ordered("https://ukamnads.icu"))
        assertEquals(StatsEndpoint.ORIGINS, StatsEndpoint.ordered(""))
    }

    @Test
    fun rewriteSimplyAppendsPath() {
        assertEquals(
            "https://api.bilibili.com/x/relation/stat?vmid=42",
            StatsEndpoint.rewrite(StatsEndpoint.API, "/x/relation/stat?vmid=42")
        )
        assertEquals(
            "https://api.live.bilibili.com/room/v1/Room/get_info?room_id=880001",
            StatsEndpoint.rewrite(StatsEndpoint.LIVE_API, "/room/v1/Room/get_info?room_id=880001")
        )
        // 空路径就是域名本身（不做任何裁剪或补斜杠，调用方自己保证 path 以 / 开头）
        assertEquals(StatsEndpoint.API, StatsEndpoint.rewrite(StatsEndpoint.API, ""))
    }

    @Test
    fun labelIsChineseAndDocsPointsToApiCollect() {
        assertEquals("B站官方接口", StatsEndpoint.label(null))
        assertEquals("B站官方接口", StatsEndpoint.label(StatsEndpoint.API))
        assertEquals("B站官方接口", StatsEndpoint.label(StatsEndpoint.LIVE_API))
        assertEquals("B站官方接口", StatsEndpoint.label("https://example.invalid"))

        assertEquals("https://github.com/SocialSisterYi/bilibili-API-collect", StatsEndpoint.docsUrl())
        assertTrue(StatsEndpoint.docsUrl().startsWith("https://"))
    }
}
