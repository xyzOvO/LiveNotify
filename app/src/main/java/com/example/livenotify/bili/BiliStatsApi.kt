package com.example.livenotify.bili

import android.util.Log
import com.example.livenotify.net.RateLimiter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import org.json.JSONObject
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * B 站主播 / 用户数据接口（第三方公开数据服务，只读）。
 *
 * 用的是 danmakus 的公开 API：B 站官方并不提供「粉丝历史」「观众月度趋势」
 * 「用户互动画像」这类数据，这些是社区长期采集后聚合出来的。
 *
 * 全部 GET/POST 均无需鉴权，也没有携带任何账号信息——只在请求里传 uid，
 * 不发送本机关注列表以外的任何内容。
 */
object BiliStatsApi {

    private const val TAG = "BiliStatsApi"

    /** 接口根地址。域名若变更只改这一处。 */
    const val BASE = "https://ukamnads.icu"

    /** 展示给用户的数据来源说明 */
    const val SOURCE_NOTE = "数据来自 danmakus.com 的公开统计（社区采集，非 B 站官方）"

    /** 上次成功的接口域，由 StatsViewModel 从设置里回灌；为空时从主节点开始试 */
    @Volatile
    private var preferredOrigin: String? = null

    /** 当前实际生效的域，界面用它显示线路 */
    @Volatile
    private var activeOrigin: String = StatsEndpoint.PRIMARY

    /** 线路变化时通知外部持久化，避免网络层直接持有 Context / DataStore */
    @Volatile
    var onOriginChanged: ((String) -> Unit)? = null

    fun setPreferredOrigin(origin: String?) {
        preferredOrigin = origin?.takeIf { it in StatsEndpoint.ORIGINS }
    }

    fun lineLabel(): String = StatsEndpoint.label(activeOrigin)

    /** 接口文档跟当前线路同源，主域不可用时备用域的 swagger 一样能打开 */
    fun docsUrl(): String = StatsEndpoint.docsUrl(activeOrigin)

    private val limiter = RateLimiter(800L)

    /**
     * 分析类请求要等服务端扫历史场次，耗时明显长于普通查询，
     * 因此用独立的客户端，超时放宽（但仍设上限，避免界面卡死）。
     */
    private val slowClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .connectionPool(ConnectionPool(2, 3, TimeUnit.MINUTES))
            .build()
    }

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"

    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    /**
     * 统计接口（尤其分析结果）可能比主监控大：历史场次多时结果明显更大，
     * 这里给到 16MB，比主监控的 2MB 宽松；只为挡住异常无限响应，不误伤正常数据。
     */
    internal const val MAX_BODY_BYTES: Long = 16L * 1024 * 1024
    private val UTF_8: java.nio.charset.Charset = StandardCharsets.UTF_8

    /**
     * 照搬 net/Http.kt：execute() 是阻塞调用，协程取消不会自动打断它。
     * 用 invokeOnCompletion 把 Call 与当前协程绑定——analysisJob.cancel() 时
     * Call 会被立刻 cancel，不必等 readTimeout(30s)/callTimeout(60s)。
     * 与 Http.kt 主监控的取消策略相互独立，互不影响。
     */
    private suspend fun <T> Call.runCancellable(block: (Response) -> T): T {
        val job = coroutineContext[Job]
        val handle = job?.invokeOnCompletion { if (job.isCancelled) cancel() }
        try {
            return execute().use(block)
        } catch (t: Throwable) {
            // Call.cancel() 会让 execute() 抛 IOException；若协程已取消，转成
            // CancellationException，让取消沿调用链穿透（不被当成失败响应去换域重试）。
            if (job?.isCancelled == true) throw CancellationException("请求已取消", t)
            throw t
        } finally {
            handle?.dispose()
        }
    }

    // ── 响应读取（含大小上限，纯函数便于单测） ──────────────────────────

    /** 纯函数：声明的 Content-Length 是否超限（-1 表示未知，不算超限） */
    internal fun declaredTooLarge(contentLength: Long, maxBytes: Long = MAX_BODY_BYTES): Boolean =
        contentLength > maxBytes

    /** 纯函数：流式累计字节数是否超过上限 */
    internal fun totalTooLarge(total: Long, maxBytes: Long = MAX_BODY_BYTES): Boolean =
        total > maxBytes

    /**
     * 读响应体：先看 Content-Length，再流式计数，超限立即抛异常。
     * 抽成纯函数（不依赖 Android/JVM 网络实现），便于 JVM 单测。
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

    /** 主播概览 + 粉丝走势（一次请求拿到，含粉丝总数与历史点位） */
    suspend fun channel(uid: Long): ChannelStats {
        val text = getText("$BASE/api/v2/channel?uId=$uid&includeLive=false&includeExtra=false")
        val root = JSONObject(text)
        ensureOk(root, "主播数据")
        val data = root.optJSONObject("data") ?: throw BiliApiException("主播数据为空")
        val ch = data.optJSONObject("channel") ?: throw BiliApiException("没有收录该主播的数据")
        val fans = ArrayList<FansPoint>()
        data.optJSONArray("fansHistory")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = o.optLong("t", 0L)
                val v = o.optInt("v", 0)
                if (t > 0L) fans.add(FansPoint(t, v))
            }
        }
        return ChannelStats(
            uid = ch.optLong("uId", uid),
            name = ch.text("uName"),
            roomId = ch.optLong("roomId", 0L),
            faceUrl = ch.text("faceUrl"),
            isLiving = ch.optBoolean("isLiving", false),
            title = ch.text("title"),
            sign = ch.text("sign"),
            fansCount = ch.optInt("fansCount", 0),
            followCount = ch.optInt("followCount", 0),
            totalDanmaku = ch.optLong("totalDanmakuCount", 0L),
            totalIncome = ch.optDouble("totalIncome", 0.0),
            liveCount = ch.optLong("totalLiveCount", 0L),
            liveSeconds = ch.optLong("totalLiveSecond", 0L),
            lastLiveAt = ch.optLong("lastLiveDate", 0L),
            // 服务端最近一次刷新统计的时间：粉丝、总收入这些数字都截至这个时刻
            lastStatAt = ch.optLong("lastUpdateStatAt", 0L),
            fansHistory = fans.sortedBy { it.at }
        )
    }

    /** 月度互动观众趋势：观众数 / 新观众 / 回访 / 付费人数 / 上舰 / 打赏金额 */
    suspend fun audienceTrend(uid: Long): List<TrendMonth> {
        val text = getText("$BASE/api/v2/channel/audience-trend?uId=$uid")
        val root = JSONObject(text)
        ensureOk(root, "观众趋势")
        val months = root.optJSONObject("data")?.optJSONArray("months") ?: return emptyList()
        val out = ArrayList<TrendMonth>(months.length())
        for (i in 0 until months.length()) {
            val o = months.optJSONObject(i) ?: continue
            out.add(
                TrendMonth(
                    month = o.text("month"),
                    viewers = o.optInt("viewers", 0),
                    newViewers = o.optInt("newViewers", 0),
                    returning = o.optInt("returningViewers", 0),
                    payers = o.optInt("payers", 0),
                    guards = o.optInt("guardBuyers", 0),
                    paidYuan = o.optLong("paidMilli", 0L) / 1000.0
                )
            )
        }
        return out.sortedBy { it.month }
    }

    /** 生涯统计（总场次 / 活跃天数 / 总时长 / 弹幕总量 / 总收入） */
    suspend fun career(uid: Long): CareerStats? {
        val text = getText("$BASE/api/v2/wiki/channel/$uid/career")
        val root = JSONObject(text)
        if (root.optInt("code", 0) != 200) return null
        val overall = root.optJSONObject("data")?.optJSONObject("overall") ?: return null
        return CareerStats(
            liveCount = overall.optInt("liveCount", 0),
            activeDays = overall.optInt("activeDays", 0),
            liveSeconds = overall.optLong("liveDurationSeconds", 0L),
            danmaku = overall.optLong("danmakuCount", 0L),
            income = overall.optDouble("totalIncome", 0.0),
            firstLiveAt = overall.text("firstLiveAt"),
            lastLiveAt = overall.text("lastLiveAt")
        )
    }

    /**
     * 某用户最近的互动记录（发言 / 礼物 / 上舰 / 醒目留言），按时间倒序、最近在前。
     *
     * 数据源是「用户历史」接口：返回该用户出现过的直播场次，每场附他本人的
     * 弹幕/打赏记录。服务端的排序是「场次按开播倒序、场次内记录按时间正序」，
     * 直接拼接会让时间来回跳——所以必须摊平成单条事件后按 ts 整体重排，
     * 每条事件的时间、类型、内容、直播间来自同一个对象，行内永不错位。
     */
    suspend fun recentEvents(userId: Long, limit: Int = 30): List<UserEvent> {
        val out = ArrayList<UserEvent>()
        // 多取几页再排序截断，保证「最近 N 条」真的是最近 N 条，而不是最近几场里的 N 条
        var page = 1
        while (page <= 3) {
            val text = getText("$BASE/api/v3/users/$userId/history?page=$page&pageSize=10&hideOnlyEnter=true")
            val root = JSONObject(text)
            ensureOk(root, "互动记录")
            val data = root.optJSONObject("data") ?: break
            val items = data.optJSONArray("items") ?: break
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val channelName = item.optJSONObject("channel")?.text("uName").orEmpty()
                val liveTitle = item.optJSONObject("live")?.text("title").orEmpty()
                val records = item.optJSONObject("danmakus")?.optJSONArray("records") ?: continue
                for (j in 0 until records.length()) {
                    val r = records.optJSONObject(j) ?: continue
                    val type = r.optInt("type", -1)
                    // 进场（4）不算实质互动，混进来会把列表灌成一串「进场」
                    if (type == 4) continue
                    val desc = eventText(type, r.optJSONObject("payload"))
                    out.add(UserEvent(r.optLong("ts", 0L), type, desc, channelName, liveTitle))
                }
            }
            if (!data.optBoolean("hasMore", false)) break
            page++
        }
        return out.sortedByDescending { it.ts }.take(limit)
    }

    /** 把一条记录的 payload 整理成人话；空文本也保留条目，由界面显示占位符 */
    private fun eventText(type: Int, p: JSONObject?): String = when (type) {
        0 -> p?.text("rawText").orEmpty().ifBlank {
            // payloadKind=2 的弹幕是房间表情，payload 里只有 roomEmojiId，没有文字
            if (p?.has("roomEmojiId") == true) "［表情］" else ""
        }
        // 礼物（1）与上舰（2）的 payload 同形：{name, count, price}
        1, 2 -> {
            val name = p?.text("name").orEmpty().ifBlank { "礼物" }
            val count = p?.optInt("count", 0) ?: 0
            val price = p?.optDouble("price", 0.0) ?: 0.0
            buildString {
                append(name)
                if (count > 1) append(" ×").append(count)
                if (price > 0) {
                    append(" ¥")
                    append(if (price == price.toLong().toDouble()) price.toLong().toString() else "%.2f".format(price))
                }
            }
        }
        3 -> p?.text("text").orEmpty().ifBlank { p?.text("rawText").orEmpty() }
        else -> p?.text("rawText").orEmpty().ifBlank { p?.text("text").orEmpty() }
    }

    /**
     * 分析某个用户在直播间的互动行为。
     *
     * 服务端是异步任务：创建 → 轮询状态 → 取结果（MessagePack）。
     * [onProgress] 会收到 0~100 的进度与阶段文案。
     */
    suspend fun analyze(
        userId: Long,
        fromMs: Long,
        toMs: Long,
        onProgress: (percent: Int, message: String) -> Unit
    ): UserAnalysis {
        val body = JSONObject()
            .put("userId", userId)
            .put("startTime", fromMs)
            .put("endTime", toMs)
            .toString()

        // 服务端偶尔会对完全合法的请求回 400（重试一次基本就好），
        // 这里只包住「创建任务」这一步，轮询阶段失败不重试，避免重复扫库。
        val created = try {
            postText("$BASE/api/v3/user-analysis-jobs", body)
        } catch (e: BiliApiException) {
            delay(1200)
            postText("$BASE/api/v3/user-analysis-jobs", body)
        }
        val jobId = JSONObject(created).text("jobId")
        if (jobId.isBlank()) throw BiliApiException("分析任务创建失败")

        // 轮询：服务端实测 3 秒左右完成，这里给到约 40 秒的容忍度
        var status = ""
        for (attempt in 0 until 45) {
            delay(1000)
            val st = JSONObject(getText("$BASE/api/v3/user-analysis-jobs/$jobId"))
            status = st.text("status")
            val ev = st.optJSONObject("latestEvent")
            val p = ev?.optDouble("progress", 0.0)?.toInt() ?: 0
            val msg = ev?.text("message").orEmpty()
            val loaded = ev?.optInt("loadedLives", 0) ?: 0
            val total = ev?.optInt("totalLives", 0) ?: 0
            onProgress(
                p.coerceIn(0, 100),
                when {
                    total > 0 -> "$msg $loaded/$total 场"
                    msg.isNotBlank() -> msg
                    else -> "分析中…"
                }
            )
            if (status.equals("completed", true)) break
            if (status.equals("failed", true) || status.equals("canceled", true) ||
                status.equals("cancelled", true)
            ) {
                throw BiliApiException("分析失败" + if (msg.isNotBlank()) "：$msg" else "")
            }
        }
        if (!status.equals("completed", true)) throw BiliApiException("分析用时过长，把时间范围调小一点再试")

        onProgress(100, "整理结果…")
        val bytes = getBytes("$BASE/api/v3/user-analysis-jobs/$jobId/result")
        val root = MsgPack.decode(bytes).asMap() ?: throw BiliApiException("结果解析失败")
        return parseAnalysis(root)
    }

    // ── 解析 ────────────────────────────────────────────────────────────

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

    // ── HTTP ────────────────────────────────────────────────────────────

    private fun ensureOk(root: JSONObject, what: String) {
        val code = root.optInt("code", 0)
        if (code != 200) {
            val msg = root.text("message").ifBlank { "code=$code" }
            throw BiliApiException("$what 获取失败：$msg")
        }
    }

    /**
     * 所有请求统一走域链：主域失败（网络异常 / 5xx / 429）才换备用域重试一次；
     * 4xx 与业务错误换域也没用，直接把服务端的中文原因交给界面。
     * 成功后记住该域，下次不必再撞一次坏节点。全部失败时给一句明确的中文，
     * 并说明开播提醒不受影响——这是附加数据页，不能让用户以为主功能挂了。
     */
    private suspend fun <T> withFallback(what: String, block: suspend (String) -> T): T {
        var last: String? = null
        for (origin in StatsEndpoint.ordered(preferredOrigin)) {
            try {
                val result = block(origin)
                rememberOrigin(origin)
                return result
            } catch (e: BiliApiException) {
                last = e.message
                if (!e.retryable) throw e
                Log.w(TAG, "$what 在 $origin 失败，尝试下一个节点：$last")
            }
        }
        throw BiliApiException(
            "数据服务暂不可用，开播提醒不受影响" + (last?.let { "（$it）" } ?: "")
        )
    }

    private fun rememberOrigin(origin: String) {
        if (activeOrigin == origin && preferredOrigin == origin) return
        activeOrigin = origin
        preferredOrigin = origin
        onOriginChanged?.invoke(origin)
    }

    private suspend fun getText(url: String): String = withFallback("GET") { origin ->
        withContext(Dispatchers.IO) {
            limiter.pass()
            val req = Request.Builder().url(StatsEndpoint.rewrite(url, BASE, origin))
                .header("User-Agent", UA)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .build()
            try {
                slowClient.newCall(req).runCancellable { resp ->
                    if (!resp.isSuccessful) {
                        throw BiliApiException(
                            httpError(resp.code, runCatching { readBodyString(resp) }.getOrNull()),
                            retryable = resp.code >= 500 || resp.code == 429
                        )
                    }
                    readBodyString(resp)
                }
            } catch (e: BiliApiException) {
                throw e
            } catch (ce: CancellationException) {
                // 协程取消穿透：Call.cancel() 后的 IOException 已被 runCancellable
                // 转成 CancellationException，不能再被当成网络失败换域重试，
                // 否则 cancelAnalysis 后服务端会继续收到下一个节点的请求。
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "GET $url failed: ${t.message}")
                throw BiliApiException("网络请求失败，请稍后重试", retryable = true)
            }
        }
    }

    private suspend fun postText(url: String, body: String): String = withFallback("POST") { origin ->
        withContext(Dispatchers.IO) {
            limiter.pass()
            val req = Request.Builder().url(StatsEndpoint.rewrite(url, BASE, origin))
                .header("User-Agent", UA)
                .header("Accept", "application/json")
                .post(body.toRequestBody(JSON_TYPE))
                .build()
            try {
                slowClient.newCall(req).runCancellable { resp ->
                    if (!resp.isSuccessful) {
                        throw BiliApiException(
                            httpError(resp.code, runCatching { readBodyString(resp) }.getOrNull()),
                            retryable = resp.code >= 500 || resp.code == 429
                        )
                    }
                    readBodyString(resp)
                }
            } catch (e: BiliApiException) {
                throw e
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "POST $url failed: ${t.message}")
                throw BiliApiException("网络请求失败，请稍后重试", retryable = true)
            }
        }
    }

    private suspend fun getBytes(url: String): ByteArray = withFallback("GET(bytes)") { origin ->
        withContext(Dispatchers.IO) {
            limiter.pass()
            val req = Request.Builder().url(StatsEndpoint.rewrite(url, BASE, origin))
                .header("User-Agent", UA)
                .header("Accept", "application/x-msgpack")
                .build()
            try {
                slowClient.newCall(req).runCancellable { resp ->
                    if (!resp.isSuccessful) {
                        throw BiliApiException(
                            httpError(resp.code, null),
                            retryable = resp.code >= 500 || resp.code == 429
                        )
                    }
                    readBodyBytes(resp)
                }
            } catch (e: BiliApiException) {
                throw e
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "GET(bytes) $url failed: ${t.message}")
                throw BiliApiException("结果下载失败，请稍后重试", retryable = true)
            }
        }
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

/**
 * [retryable] 为 true 才允许换备用域重试。默认 false：业务错误（400 日期范围、
 * 主播未收录、任务失败等）换多少个域结果都一样，重试只是白白多一次请求。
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
    val followCount: Int,
    val totalDanmaku: Long,
    val totalIncome: Double,
    val liveCount: Long,
    val liveSeconds: Long,
    val lastLiveAt: Long,
    /** 统计快照的更新时间（毫秒）；0 表示服务端没给 */
    val lastStatAt: Long,
    val fansHistory: List<FansPoint>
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

/**
 * 把服务端的错误原文带出来：只报「HTTP 400」等于什么都没说。
 * 服务端错误体是 `{"message":"无效的日期范围"}` 这种形状，直接把中文取出来。
 */
private fun httpError(code: Int, body: String?): String {
    val detail = body?.trim()?.take(200)?.replace("\n", " ").orEmpty()
    if (code == 429) return "请求太频繁，稍等一会儿再试"
    if (code == 504 || code == 502) return "服务端处理超时，把时间范围调小一点再试"
    if (detail.isBlank()) return "HTTP $code"
    val msg = runCatching { JSONObject(detail).text("message") }.getOrNull()
    return if (!msg.isNullOrBlank()) msg else "HTTP $code：$detail"
}

/** org.json 的 optString 遇 JSON null 会返回字符串 "null"，这里统一抹平 */
private fun JSONObject.text(key: String): String =
    optString(key, "").let { if (it == "null") "" else it }
