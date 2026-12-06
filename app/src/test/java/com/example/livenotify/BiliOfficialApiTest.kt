package com.example.livenotify.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 官方接口解析函数的回归测试（纯 JVM，不联网）。
 *
 * 解析全部走 [com.example.livenotify.util.MiniJson]，不碰 android 的 org.json，
 * 所以在 JVM 单测里能真正跑到「字段缺失 / code 非 0 / 非 JSON」这些分支。
 *
 * 所有测试数据都是虚构的（uid / 房间号 / 昵称全部假值），只断言结构与数值，
 * 不对应任何真实主播。
 */
class BiliOfficialApiTest {

    @Test
    fun parseFollowerReadsDataFollower() {
        val text = """{"code":0,"message":"0","data":{"mid":900000001,"follower":123456,"following":7}}"""
        assertEquals(123456, BiliOfficialApi.parseFollower(text))
    }

    @Test
    fun parseFollowerRejectsBusinessError() {
        // code != 0 表示业务失败（例如用户不存在 / 被风控），不能把缺省值当成 0 粉丝
        assertNull(BiliOfficialApi.parseFollower("""{"code":-404,"message":"啥都木有","data":null}"""))
        assertNull(BiliOfficialApi.parseFollower("""{"code":0,"message":"0"}"""))
    }

    @Test
    fun parseFollowerRejectsBrokenInput() {
        assertNull(BiliOfficialApi.parseFollower(""))
        assertNull(BiliOfficialApi.parseFollower("   "))
        assertNull(BiliOfficialApi.parseFollower("not json at all"))
        assertNull(BiliOfficialApi.parseFollower("""{"code":0}"""))
        assertNull(BiliOfficialApi.parseFollower("""{"code":0,"data":{"following":7}}"""))
        // 字段存在但不是数字（接口异常时的字符串）同样按缺失处理
        assertNull(BiliOfficialApi.parseFollower("""{"code":0,"data":{"follower":"1234"}}"""))
    }

    @Test
    fun parseFollowerClampsNegativeToZero() {
        assertEquals(0, BiliOfficialApi.parseFollower("""{"code":0,"data":{"follower":-5}}"""))
    }

    @Test
    fun parseAnchorReadsInfo() {
        val text = """
            {"code":0,"data":{"info":{"uid":900000001,"uname":"测试主播甲","face":"https://example.invalid/a.png"}}}
        """.trimIndent()
        val anchor = BiliOfficialApi.parseAnchor(text)
        assertEquals(BiliOfficialApi.Anchor(900000001L, "测试主播甲", "https://example.invalid/a.png"), anchor)
    }

    @Test
    fun parseAnchorAllowsEmptyFaceButNotEmptyName() {
        assertNull(BiliOfficialApi.parseAnchor("""{"code":0}"""))
        assertNull(BiliOfficialApi.parseAnchor("""{"code":0,"data":{"info":{"uid":0,"uname":"测试主播乙"}}}"""))
        assertNull(BiliOfficialApi.parseAnchor("""{"code":0,"data":{"info":{"uid":900000002,"uname":""}}}"""))
        assertNull(BiliOfficialApi.parseAnchor("""{"code":-1,"data":{"info":{"uid":900000002,"uname":"测试主播乙"}}}"""))
        assertNull(BiliOfficialApi.parseAnchor(""))

        val noFace = BiliOfficialApi.parseAnchor("""{"code":0,"data":{"info":{"uid":900000003,"uname":"测试主播丙"}}}""")
        assertEquals(BiliOfficialApi.Anchor(900000003L, "测试主播丙", ""), noFace)
    }

    @Test
    fun parseRoomInfoReadsAttentionOnlineAndLiveStatus() {
        val text = """
            {"code":0,"data":{"room_id":880001,"uid":900000001,"attention":4321,"online":12,"live_status":1}}
        """.trimIndent()
        assertEquals(BiliOfficialApi.RoomInfo(attention = 4321, online = 12, liveStatus = 1), BiliOfficialApi.parseRoomInfo(text))
    }

    @Test
    fun parseRoomInfoDefaultsMissingCountersToZero() {
        // live_status 是开播判断的唯一依据，必须有；attention/online 部分老房间不返回，按 0
        val text = """{"code":0,"data":{"room_id":880002,"live_status":0}}"""
        assertEquals(BiliOfficialApi.RoomInfo(attention = 0, online = 0, liveStatus = 0), BiliOfficialApi.parseRoomInfo(text))
    }

    @Test
    fun parseRoomInfoRejectsMissingLiveStatusOrError() {
        assertNull(BiliOfficialApi.parseRoomInfo("""{"code":0,"data":{"attention":1,"online":2}}"""))
        assertNull(BiliOfficialApi.parseRoomInfo("""{"code":-400,"message":"请求错误"}"""))
        assertNull(BiliOfficialApi.parseRoomInfo(""))
        assertNull(BiliOfficialApi.parseRoomInfo("<html>502 Bad Gateway</html>"))
    }

    @Test
    fun parseGuardCountReadsInfoNum() {
        val text = """{"code":0,"data":{"info":{"num":37,"page":1,"now":1700000000000},"list":[]}}"""
        assertEquals(37, BiliOfficialApi.parseGuardCount(text))
    }

    @Test
    fun parseGuardCountRejectsMissingInfoNum() {
        assertNull(BiliOfficialApi.parseGuardCount("""{"code":0,"data":{}}"""))
        assertNull(BiliOfficialApi.parseGuardCount("""{"code":0,"data":{"info":{}}}"""))
        assertNull(BiliOfficialApi.parseGuardCount("""{"code":-500,"data":{"info":{"num":37}}}"""))
        assertNull(BiliOfficialApi.parseGuardCount("[]"))
        assertNull(BiliOfficialApi.parseGuardCount(""))
    }
}
