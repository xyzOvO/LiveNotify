package com.example.livenotify.bili

import com.example.livenotify.net.Http
import com.example.livenotify.net.RateLimiter
import com.example.livenotify.util.MiniJson
import kotlinx.coroutines.CancellationException

/**
 * B 站官方公开接口（免登录、无需 Cookie）。
 *
 * 原第三方社区数据源（danmakus 系列域名）已永久关站，统计页只保留官方能拿到的
 * **当前值**：粉丝数、直播间关注数、在线人数、开播状态、上舰数；历史曲线由本机
 * 按天积累（见 [StatsHistory]）。
 *
 * 解析全部走纯 Kotlin 的 [MiniJson]：Android 的 org.json 在 JVM 单测里是桩，
 * 用了它就没法把「字段缺失 / code 异常」这些分支真正测到。解析函数不抛异常，
 * 任何异常输入一律返回 null，由上层决定显示「暂无数据」还是退回缓存。
 */
internal object BiliOfficialApi {

    /** 主播资料（直播间的 up 主信息） */
    data class Anchor(val uid: Long, val uname: String, val face: String)

    /** 直播间信息：关注数、在线人数、开播状态 */
    data class RoomInfo(val attention: Int, val online: Int, val liveStatus: Int)

    /**
     * 官方接口对同一 IP 有频率限制，多个请求之间拉开一点间隔；
     * 懒加载，保证 JVM 单测只调解析函数时不会碰网络相关的初始化。
     */
    private val limiter: RateLimiter by lazy { RateLimiter(900L) }

    // ── 纯解析：不抛异常，异常/字段缺失返回 null ──────────────────────

    /**
     * `/x/relation/stat?vmid=` → `data.follower`（粉丝数）。
     *
     * code 必须为 0；`data`、`follower` 缺失或不是数字都返回 null。
     * 负数一律压到 0：接口理论上不给负值，但也不能把负数直接摆到界面上。
     */
    fun parseFollower(text: String): Int? {
        val data = okData(text) ?: return null
        val follower = data.long("follower") ?: return null
        return follower.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * `/live_user/v1/UserInfo/get_anchor_in_room?roomid=` → `data.info` 的
     * uid / uname / face。uid 缺失或非正、uname 为空都算异常；face 允许为空串。
     */
    fun parseAnchor(text: String): Anchor? {
        val info = okData(text)?.map("info") ?: return null
        val uid = info.long("uid") ?: return null
        if (uid <= 0L) return null
        val uname = info.str("uname") ?: return null
        return Anchor(uid = uid, uname = uname, face = info.str("face").orEmpty())
    }

    /**
     * `/room/v1/Room/get_info?room_id=` → `data` 的 attention / online / live_status。
     *
     * `live_status` 是判断开播的唯一依据，缺了就没法判断，直接返回 null；
     * attention / online 缺失时按 0 处理（这两个字段部分老房间不返回）。
     */
    fun parseRoomInfo(text: String): RoomInfo? {
        val data = okData(text) ?: return null
        val liveStatus = data.long("live_status") ?: return null
        return RoomInfo(
            attention = data.long("attention").intOrZero(),
            online = data.long("online").intOrZero(),
            liveStatus = liveStatus.intOrZero()
        )
    }

    /**
     * `/xlive/app-room/v2/guardTab/topList` → `data.info.num`（当前大航海人数）。
     * num 缺失（例如未开通大航海）返回 null，由上层按 0 展示。
     */
    fun parseGuardCount(text: String): Int? {
        val info = okData(text)?.map("info") ?: return null
        val num = info.long("num") ?: return null
        return num.intOrZero()
    }

    // ── 网络：失败一律返回 null，绝不往界面抛异常 ─────────────────────

    suspend fun follower(mid: Long): Int? {
        if (mid <= 0L) return null
        val text = fetch("${StatsEndpoint.API}/x/relation/stat?vmid=$mid") ?: return null
        return parseFollower(text)
    }

    suspend fun anchor(roomId: Long): Anchor? {
        if (roomId <= 0L) return null
        val text = fetch("${StatsEndpoint.LIVE_API}/live_user/v1/UserInfo/get_anchor_in_room?roomid=$roomId")
            ?: return null
        return parseAnchor(text)
    }

    suspend fun roomInfo(roomId: Long): RoomInfo? {
        if (roomId <= 0L) return null
        val text = fetch("${StatsEndpoint.LIVE_API}/room/v1/Room/get_info?room_id=$roomId") ?: return null
        return parseRoomInfo(text)
    }

    /** 上舰人数需要同时给直播间号和主播 uid（ruid） */
    suspend fun guardCount(roomId: Long, ruid: Long): Int? {
        if (roomId <= 0L || ruid <= 0L) return null
        val text = fetch(
            "${StatsEndpoint.LIVE_API}/xlive/app-room/v2/guardTab/topList" +
                "?roomid=$roomId&ruid=$ruid&page=1&page_size=1"
        ) ?: return null
        return parseGuardCount(text)
    }

    /** 统一走 net.Http（含节流与有限重试）；协程取消原样抛出，其余异常吞成 null */
    private suspend fun fetch(url: String): String? = try {
        Http.getJson(url, limiter)
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        null
    }

    // ── 解析辅助 ──────────────────────────────────────────────────────

    /** 解析根对象并校验 `code == 0`，其余情况返回 null */
    private fun okData(text: String): Map<*, *>? {
        if (text.isBlank()) return null
        val parsed = try {
            MiniJson.parse(text)
        } catch (t: Throwable) {
            null
        }
        val root = parsed as? Map<*, *> ?: return null
        val code = root.long("code") ?: return null
        if (code != 0L) return null
        return root.map("data")
    }

    private fun Map<*, *>.map(key: String): Map<*, *>? = this[key] as? Map<*, *>

    /** 数字字段；字符串形式的数字不算「有值」，避免把 "123" 当成合法计数 */
    private fun Map<*, *>.long(key: String): Long? = (this[key] as? Number)?.toLong()

    /** 字符串字段；空白串视为缺失（接口常把空昵称写成 ""） */
    private fun Map<*, *>.str(key: String): String? = (this[key] as? String)?.takeIf { it.isNotBlank() }

    /** 计数类字段的收口：负数归 0，超过 Int 上限的异常值也不会翻转成负数 */
    private fun Long?.intOrZero(): Int = (this ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
}
