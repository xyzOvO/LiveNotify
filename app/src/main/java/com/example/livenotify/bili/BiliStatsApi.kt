package com.example.livenotify.bili

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * B 站主播 / 用户数据接口。
 *
 * 历史背景：这里原来接的是 danmakus 的第三方社区数据服务（粉丝历史、月度观众趋势、
 * 生涯统计、逐条互动记录）。该系列域名已永久关站（ukamnads.icu 返 410、
 * api.ukamnads.icu 返 521、api.danmakus.com 返 530），相关请求与换域重试全部删除。
 *
 * 现在只剩 B 站官方公开接口能拿到的**当前值**（见 [BiliOfficialApi]），粉丝曲线
 * 由本机按天积累（见 [StatsHistory]）。所有请求免登录、不带任何账号信息。
 */
object BiliStatsApi {

    /** 展示给用户的数据来源说明 */
    const val SOURCE_NOTE = "数据来自 B 站官方公开接口；粉丝/上舰历史由本机按天记录"

    /**
     * 线路变化回调。官方接口只有一套域名、没有备用节点，**不会再被调用**；
     * 保留这个字段是因为界面层还按「线路可能变化」的旧结构绑定了一次。
     */
    @Volatile
    var onOriginChanged: ((String) -> Unit)? = null

    /** 页脚的数据来源标签（官方接口） */
    fun lineLabel(): String = StatsEndpoint.label(StatsEndpoint.API)

    /** 接口字段说明文档 */
    fun docsUrl(): String = StatsEndpoint.docsUrl()

    /**
     * 响应体上限：官方接口的统计结果不含历史列表，远小于旧分析接口；
     * 仍设一个上限，只为挡住异常无限响应，不误伤正常数据。
     */
    internal const val MAX_BODY_BYTES: Long = 16L * 1024 * 1024
    private val UTF_8: java.nio.charset.Charset = StandardCharsets.UTF_8

    // ── 响应读取（含大小上限，纯函数便于单测） ──────────────────────────

    /** 纯函数：声明的 Content-Length 是否超限（-1 表示未知，不算超限） */
    internal fun declaredTooLarge(contentLength: Long, maxBytes: Long = MAX_BODY_BYTES): Boolean =
        contentLength > maxBytes

    /** 纯函数：流式累计字节数是否超过上限 */
    internal fun totalTooLarge(total: Long, maxBytes: Long = MAX_BODY_BYTES): Boolean =
        total > maxBytes

    /**
     * 读响应体：先看 Content-Length，再流式计数，超限立即抛异常。
     * 抽成纯函数（不依赖 Android 网络实现），便于 JVM 单测。
     */
    internal fun readBodyString(resp: Response, maxBytes: Long = MAX_BODY_BYTES): String {
        val body = resp.body ?: throw BiliApiException("空响应", retryable = true)
        if (declaredTooLarge(body.contentLength(), maxBytes)) throw BiliApiException("响应过大", retryable = true)
        body.source().use { source ->
            val buf = Buffer()
            var total = 0L
            while (total <= maxBytes) {
                val read = source.read(buf, maxBytes + 1 - total)
                if (read <= 0L) break
                total += read
            }
            if (totalTooLarge(total, maxBytes)) throw BiliApiException("响应过大", retryable = true)
            return buf.readString(UTF_8)
        }
    }

    internal fun readBodyBytes(resp: Response, maxBytes: Long = MAX_BODY_BYTES): ByteArray {
        val body = resp.body ?: throw BiliApiException("空响应", retryable = true)
        if (declaredTooLarge(body.contentLength(), maxBytes)) throw BiliApiException("结果过大", retryable = true)
        body.source().use { source ->
            val buf = Buffer()
            var total = 0L
            while (total <= maxBytes) {
                val read = source.read(buf, maxBytes + 1 - total)
                if (read <= 0L) break
                total += read
            }
            if (totalTooLarge(total, maxBytes)) throw BiliApiException("结果过大", retryable = true)
            return buf.readByteArray()
        }
    }

    // ── 对外接口 ────────────────────────────────────────────────────────

    /**
     * 主播概览：官方接口只给当前值，四个请求并行发出（内部共用节流器，实际串行排队）。
     *
     * - [ChannelStats.fansCount] ← 粉丝数（`x/relation/stat`）
     * - [ChannelStats.followCount] ← **直播间的关注数**（`room/get_info` 的 attention，
     *   不是账号总粉丝数，两个数不是一回事）
     * - [ChannelStats.guardsCount] ← 当前大航海人数（`guardTab/topList`）
     * - 昵称 / 头像 / 开播状态 ← 主播资料与房间信息
     *
     * 粉丝数与房间信息**都**失败时返回 null，让界面显示「没取到数据」，
     * 而不是摆一堆 0 让人以为主播凉了。`roomId <= 0`（不知道真实房间号）时
     * 只取粉丝数，昵称/头像留空。
     */
    suspend fun channel(uid: Long, roomId: Long): ChannelStats? {
        if (uid <= 0L) return null
        val room = roomId.takeIf { it > 0L }
        return coroutineScope {
            val followerJob = async { BiliOfficialApi.follower(uid) }
            val anchorJob = room?.let { async { BiliOfficialApi.anchor(it) } }
            val roomJob = room?.let { async { BiliOfficialApi.roomInfo(it) } }
            val guardJob = room?.let { async { BiliOfficialApi.guardCount(it, uid) } }

            val follower = followerJob.await()
            val anchor = anchorJob?.await()
            val info = roomJob?.await()
            val guards = guardJob?.await()

            // 两个主数据都拿不到：这次请求算失败，交给上层提示/退回缓存
            if (follower == null && info == null) return@coroutineScope null

            ChannelStats(
                // anchor 拿不到时退化为传入的 uid，与旧行为一致（界面显示「UID xxx」）
                uid = anchor?.uid?.takeIf { it > 0L } ?: uid,
                name = anchor?.uname.orEmpty(),
                roomId = room ?: 0L,
                faceUrl = anchor?.face.orEmpty(),
                isLiving = info?.liveStatus == 1,
                // 官方房间接口只保留了关注数/在线人数，标题与签名在统计页没有来源
                title = "",
                sign = "",
                fansCount = follower ?: 0,
                followCount = info?.attention ?: 0,
                totalDanmaku = 0L,
                totalIncome = 0.0,
                liveCount = 0L,
                liveSeconds = 0L,
                lastLiveAt = 0L,
                // 官方接口没有「统计快照时间」，按本机取到的时刻记
                lastStatAt = System.currentTimeMillis(),
                // 历史由 ViewModel 用本地按天记录覆盖，这里必须为空
                fansHistory = emptyList(),
                guardsCount = guards ?: 0
            )
        }
    }

    // ── 解析 ────────────────────────────────────────────────────────────

    /**
     * 解析分析结果（MessagePack → 结构体）。纯函数，保留原实现便于回归测试。
     *
     * 注意：产生这份数据的 `user-analysis-jobs` 接口已随数据源停服，当前没有调用方。
     */
    internal fun parseAnalysis(root: Map<String, Any?>): UserAnalysis {
        val summaryMap = root["summary"].asMap()
        val insightMap = root["insights"].asMap()

        val wordCloud = LinkedHashMap<String, Int>()
        (root["wordCloud"] as? Map<*, *>)?.forEach { (k, v) ->
            val key = k?.toString() ?: return@forEach
            val n = (v as? Long)?.toInt() ?: (v as? Double)?.toInt() ?: 0
            if (key.isNotBlank() && n > 0) wordCloud[key] = n
        }

        val eventTypes = ArrayList<EventTypeStat>()
        (root["eventTypes"] as? Map<*, *>)?.forEach { (k, v) ->
            val name = k?.toString() ?: return@forEach
            val m = v.asMap() ?: return@forEach
            val count = m.int("count") ?: 0
            if (count <= 0) return@forEach
            eventTypes.add(EventTypeStat(name, count, m.double("payment") ?: 0.0))
        }

        return UserAnalysis(
            names = root.list("nameHistory").mapNotNull { it as? String },
            summary = Summary(
                messages = summaryMap?.int("totalMessages") ?: 0,
                interactions = summaryMap?.int("totalInteractions") ?: 0,
                payment = summaryMap?.double("totalPayment") ?: 0.0,
                blockCount = summaryMap?.int("blockCount") ?: 0,
                activeDays = summaryMap?.int("activeDays") ?: 0,
                appearanceLives = summaryMap?.int("appearanceLives") ?: 0,
                interactiveLives = summaryMap?.int("interactiveLives") ?: 0,
                paidLives = summaryMap?.int("paidLives") ?: 0
            ),
            insights = if (insightMap == null) null else Insights(
                repeatIndex = insightMap.double("repeaterIndex") ?: 0.0,
                maxRepeatedText = insightMap.str("maxRepeatedText"),
                maxRepeatedCount = insightMap.int("maxRepeatedCount") ?: 0,
                emojiRatio = insightMap.double("emojiRatio") ?: 0.0,
                nightOwlRatio = insightMap.double("nightOwlRatio") ?: 0.0,
                avgLength = insightMap.double("avgMessageLength") ?: 0.0,
                uniqueRatio = insightMap.double("uniqueMessageRatio") ?: 0.0
            ),
            days = root.list("activityDays").mapNotNull { it.asMap() }.map {
                DayStat(
                    date = it.str("date"),
                    messages = it.int("messages") ?: 0,
                    interactions = it.int("interactions") ?: 0,
                    payment = it.double("payment") ?: 0.0,
                    lives = it.int("lives") ?: 0
                )
            }.sortedBy { it.date },
            eventTypes = eventTypes.sortedByDescending { it.count },
            affinities = root.list("channelAffinities").mapNotNull { it.asMap() }.map {
                Affinity(
                    uid = it.long("channelUid") ?: 0L,
                    name = it.str("channelName"),
                    roomId = it.long("roomId") ?: 0L,
                    faceUrl = it.str("faceUrl"),
                    messages = it.int("messageCount") ?: 0,
                    payment = it.double("payment") ?: 0.0,
                    activeDays = it.int("activeDays") ?: 0,
                    liveCount = it.int("liveCount") ?: 0,
                    loyalty = it.double("loyaltyScore") ?: 0.0
                )
            }.sortedByDescending { it.loyalty },
            topPayments = root.list("topPayments").mapNotNull { it.asMap() }.map {
                Payment(
                    // 服务端经常不给 name（只给金额），用事件类型兜底，别在界面上留一片横线
                    name = it.str("name").ifBlank { paymentLabel(it.int("type")) },
                    amount = it.double("amount") ?: 0.0,
                    channelName = it.str("channelName"),
                    timestamp = it.long("timestamp") ?: 0L
                )
            }.sortedByDescending { it.amount },
            areas = root.list("areas").mapNotNull { it.asMap() }.map {
                AreaItem(it.str("name"), it.int("count") ?: 0)
            },
            rhythm = root.list("rhythmMatrix").map { row ->
                (row as? List<Any?>)?.map { (it as? Long)?.toInt() ?: 0 } ?: emptyList()
            },
            wordCloud = wordCloud.entries.sortedByDescending { it.value }.take(40)
                .map { it.key to it.value }
        )
    }

    /**
     * 把一条历史互动记录的 payload 整理成人话。纯函数，保留给 [UserEvent] 的旧数据用。
     *
     * 数据源已停服，暂无调用方；之后若官方接口能给出逐条记录，可以直接复用它。
     * 空文本也保留条目，由界面显示占位符。
     */
    internal fun eventText(type: Int, p: Map<*, *>?): String = when (type) {
        0 -> p.txt("rawText").ifBlank {
            // payloadKind=2 的弹幕是房间表情，payload 里只有 roomEmojiId，没有文字
            if (p?.containsKey("roomEmojiId") == true) "［表情］" else ""
        }
        // 礼物（1）与上舰（2）的 payload 同形：{name, count, price}
        1, 2 -> {
            val name = p.txt("name").ifBlank { "礼物" }
            val count = (p?.get("count") as? Number)?.toInt() ?: 0
            val price = (p?.get("price") as? Number)?.toDouble() ?: 0.0
            buildString {
                append(name)
                if (count > 1) append(" ×").append(count)
                if (price > 0) {
                    append(" ¥")
                    append(if (price == price.toLong().toDouble()) price.toLong().toString() else "%.2f".format(price))
                }
            }
        }
        3 -> p.txt("text").ifBlank { p.txt("rawText") }
        else -> p.txt("rawText").ifBlank { p.txt("text") }
    }
}

/** 打赏条目没有礼物名时，用事件类型当标题（数值见 B 站 DanmakuType 枚举） */
private fun paymentLabel(type: Int?): String = when (type) {
    0 -> "弹幕"
    1 -> "礼物"
    2 -> "上舰"
    3 -> "醒目留言"
    else -> "打赏"
}

/** MiniJson 解析出来的 map 里取字符串：缺失/类型不符给空串，后续 ifBlank 才有意义 */
private fun Map<*, *>?.txt(key: String): String = (this?.get(key) as? String).orEmpty()

/**
 * 数据层异常。[retryable] 表示「换个时间再试有意义」（网络抖动、5xx、429）；
 * 默认 false = 业务错误，重试也白搭。官方接口已无备用域，这个标记不再触发换域，
 * 仅用于把「可重试」和「没这号人」区分开。
 */
class BiliApiException(message: String, val retryable: Boolean = false) : IOException(message)

// ── 数据模型 ────────────────────────────────────────────────────────────

/** 粉丝历史点位（at 为毫秒时间戳） */
data class FansPoint(val at: Long, val value: Int)

data class ChannelStats(
    val uid: Long,
    val name: String,
    val roomId: Long,
    val faceUrl: String,
    val isLiving: Boolean,
    val title: String,
    val sign: String,
    val fansCount: Int,
    /** 直播间的关注数（不是账号总粉丝数，两个数不能混着展示） */
    val followCount: Int,
    val totalDanmaku: Long,
    val totalIncome: Double,
    val liveCount: Long,
    val liveSeconds: Long,
    val lastLiveAt: Long,
    /** 统计快照的更新时间（毫秒）；0 表示服务端没给 */
    val lastStatAt: Long,
    val fansHistory: List<FansPoint>,
    /** 当前大航海（上舰）人数；官方接口拿不到时为 0 */
    val guardsCount: Int = 0
)

data class TrendMonth(
    val month: String,
    val viewers: Int,
    val newViewers: Int,
    val returning: Int,
    val payers: Int,
    val guards: Int,
    val paidYuan: Double
)

data class CareerStats(
    val liveCount: Int,
    val activeDays: Int,
    val liveSeconds: Long,
    val danmaku: Long,
    val income: Double,
    val firstLiveAt: String,
    val lastLiveAt: String
)

data class Summary(
    val messages: Int,
    val interactions: Int,
    val payment: Double,
    val blockCount: Int,
    val activeDays: Int,
    val appearanceLives: Int,
    val interactiveLives: Int,
    val paidLives: Int
)

data class Insights(
    val repeatIndex: Double,
    val maxRepeatedText: String,
    val maxRepeatedCount: Int,
    val emojiRatio: Double,
    val nightOwlRatio: Double,
    val avgLength: Double,
    val uniqueRatio: Double
)

data class DayStat(
    val date: String,
    val messages: Int,
    val interactions: Int,
    val payment: Double,
    val lives: Int
)

data class EventTypeStat(val name: String, val count: Int, val payment: Double)

data class Affinity(
    val uid: Long,
    val name: String,
    val roomId: Long,
    val faceUrl: String,
    val messages: Int,
    val payment: Double,
    val activeDays: Int,
    val liveCount: Int,
    val loyalty: Double
)

data class Payment(
    val name: String,
    val amount: Double,
    val channelName: String,
    val timestamp: Long
)

data class AreaItem(val name: String, val count: Int)

/**
 * 单条互动记录。四个字段来自同一条服务端记录，排序时整条一起动，
 * 时间与内容、直播间永不错位。
 *
 * 数据源已停服，暂无调用方；界面仍引用这个类型，故保留。
 */
data class UserEvent(
    val ts: Long,
    /** DanmakuType 枚举值：0 弹幕 / 1 礼物 / 2 上舰 / 3 醒目留言（4 进场已被过滤） */
    val type: Int,
    val text: String,
    val channelName: String,
    val liveTitle: String
)

data class UserAnalysis(
    val names: List<String>,
    val summary: Summary,
    val insights: Insights?,
    val days: List<DayStat>,
    val eventTypes: List<EventTypeStat>,
    val affinities: List<Affinity>,
    val topPayments: List<Payment>,
    val areas: List<AreaItem>,
    val rhythm: List<List<Int>>,
    val wordCloud: List<Pair<String, Int>>
)
