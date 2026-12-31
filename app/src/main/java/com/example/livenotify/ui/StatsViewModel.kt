package com.example.livenotify.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.livenotify.Graph
import com.example.livenotify.bili.BiliApiException
import com.example.livenotify.bili.BiliStatsApi
import com.example.livenotify.bili.CareerStats
import com.example.livenotify.bili.ChannelStats
import com.example.livenotify.bili.FansPoint
import com.example.livenotify.bili.StatsCache
import com.example.livenotify.bili.StatsCacheStore
import com.example.livenotify.bili.StatsHistory
import com.example.livenotify.bili.StatsHistoryStore
import com.example.livenotify.bili.StatsPoint
import com.example.livenotify.bili.TrendMonth
import com.example.livenotify.bili.UserAnalysis
import com.example.livenotify.bili.UserEvent
import com.example.livenotify.data.StreamerEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * B 站数据页的状态。
 *
 * 关注列表只取 B 站主播——其余平台的 uid 在对方数据源里没有对应记录，
 * 列表里混进来只会让人点了没反应。
 *
 * 数据来源已从第三方社区站切到 B 站官方公开接口：官方只给**当前值**，
 * 粉丝/上舰曲线由本机按天积累（[StatsHistory]）；月度趋势与生涯统计没有官方来源。
 */
class StatsViewModel(app: Application) : AndroidViewModel(app) {

    private val dao = Graph.db.streamerDao()

    /** 数据页的本地缓存：磁盘上按主播 / 按分析任务各存一份 */
    private val cache = StatsCacheStore(app.applicationContext.filesDir)

    /** 本机按天积累的粉丝 / 上舰历史，按主播分文件 */
    private val history = StatsHistoryStore(File(app.applicationContext.filesDir, "bili-stats-history"))

    /** 数据源停服后统一给用户的说明（分析与互动记录共用同一句） */
    private val SOURCE_GONE = "原第三方数据源已停止服务，该功能暂不可用"

    /** 数据接口当前线路，界面页脚直接显示；官方接口只有一套域，固定为「B站官方接口」 */
    private val _lineLabel = MutableStateFlow(BiliStatsApi.lineLabel())
    val lineLabel: StateFlow<String> = _lineLabel

    /** 关注中的 B 站主播 */
    val biliStreamers: StateFlow<List<StreamerEntity>> = dao.observeAll()
        .map { list -> list.filter { it.platformId == "bilibili" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ── 主播数据（粉丝走势 / 生涯） ──────────────────────────────────
    data class ChannelUi(
        val loading: Boolean = false,
        val uid: Long = 0L,
        val channel: ChannelStats? = null,
        val trend: List<TrendMonth> = emptyList(),
        val career: CareerStats? = null,
        val error: String? = null,
        /** 这份数据是什么时候取回来的；0 表示还没有任何数据 */
        val savedAt: Long = 0L,
        /** 本次展示的是磁盘缓存（没有发起请求） */
        val fromCache: Boolean = false
    )

    private val _channelUi = MutableStateFlow(ChannelUi())
    val channelUi: StateFlow<ChannelUi> = _channelUi

    private var channelJobToken = 0

    /**
     * 读取某个主播的概览与粉丝曲线。
     *
     * 官方接口只给「当前」粉丝数 / 开播状态 / 上舰数，曲线来自本机按天积累的
     * [StatsHistory]；月度趋势与生涯统计的原数据源已永久停服，恒为空 / null。
     *
     * 有缓存就先展示缓存（同样用本地历史把曲线补齐），**不再自动请求**：
     * 官方接口对 IP 有频率限制，来回切主播不该每次都打一遍。要最新数据得用户点「刷新」。
     */
    fun load(uid: Long, force: Boolean = false) {
        if (uid <= 0L) return
        val cur = _channelUi.value
        if (shouldSkipLoad(
                force = force,
                curUid = cur.uid,
                curLoading = cur.loading,
                curHasData = cur.channel != null,
                uid = uid
            )
        ) return
        val token = ++channelJobToken
        viewModelScope.launch {
            val keep = _channelUi.value.takeIf { it.uid == uid }
            // UID 是账号号；房间信息、上舰人数要的是直播间号，先从关注列表里查
            val roomId = withContext(Dispatchers.IO) { resolveRoomId(uid) }
            if (!force) {
                val cached = withContext(Dispatchers.IO) { cache.readChannel(uid) }
                if (token != channelJobToken) return@launch
                if (cached != null) {
                    // 缓存里的曲线可能是旧的（还带着停服数据源的点位），用本地历史整体覆盖。
                    // 这里只读不写盘：缓存里的粉丝数是上次请求时的旧值，写进去会把今天的新点冲掉。
                    val shown = overlayHistory(uid, cached.channel)
                    _channelUi.value = ChannelUi(
                        uid = uid,
                        channel = shown,
                        trend = emptyList(),
                        career = null,
                        savedAt = cached.savedAt,
                        fromCache = true
                    )
                    return@launch
                }
            }
            // 刷新时保留旧内容，只在顶部转圈：整页闪成骨架屏比看着旧数据更让人焦躁
            _channelUi.value = ChannelUi(
                loading = true,
                uid = uid,
                channel = keep?.channel,
                trend = emptyList(),
                career = null,
                savedAt = keep?.savedAt ?: 0L,
                fromCache = keep?.channel != null
            )

            var fresh: ChannelStats? = null
            var firstError: String? = null
            try {
                fresh = BiliStatsApi.channel(uid, roomId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                firstError = t.userMessage()
            }
            if (token != channelJobToken) return@launch
            val prevChannel = keep?.channel
            // 官方接口偶尔只回一部分（例如主播资料接口抖动）：展示用的身份信息不能因为
            // 一次残缺响应就被清掉，否则界面只剩「UID xxx」
            val merged = if (fresh != null && prevChannel != null) fresh.copy(
                name = fresh.name.ifBlank { prevChannel.name },
                faceUrl = fresh.faceUrl.ifBlank { prevChannel.faceUrl },
                sign = fresh.sign.ifBlank { prevChannel.sign },
                title = fresh.title.ifBlank { prevChannel.title }
            ) else fresh
            val channel = merged?.let { recordHistory(uid, it) }
            if (channel != null) {
                val now = System.currentTimeMillis()
                withContext(Dispatchers.IO) {
                    runCatching {
                        // 趋势 / 生涯已无数据源，缓存里也写空，别把旧缓存里的死数据再带回来
                        cache.writeChannel(StatsCache.ChannelEntry(now, channel, emptyList(), null))
                    }
                }
                _channelUi.value = ChannelUi(
                    loading = false, uid = uid, channel = channel,
                    trend = emptyList(), career = null, savedAt = now
                )
            } else {
                // 请求失败：旧数据留着，只在上面挂一条失败原因
                _channelUi.value = ChannelUi(
                    loading = false,
                    uid = uid,
                    channel = prevChannel,
                    trend = emptyList(),
                    career = null,
                    savedAt = keep?.savedAt ?: 0L,
                    fromCache = prevChannel != null,
                    error = firstError ?: "没有取到该主播的数据"
                )
            }
        }
    }

    /** 用户主动刷新：绕过缓存重新请求 */
    fun reload() {
        val uid = _channelUi.value.uid
        if (uid > 0) load(uid, force = true)
    }

    /**
     * 从关注列表里取直播间的真实房间号。
     *
     * B 站的 anchorId 是 UID，官方直播间接口要的是房间号：
     *  - 优先取 roomUrl（[com.example.livenotify.platform.BilibiliPlatform] 写入的就是
     *    `live.bilibili.com/<房间号>`）；
     *  - 退而取 displayId，但它可能与 UID 相同（当年没解析到房间号时的占位），
     *    这种情况按「房间号未知」处理——宁可少显示昵称/上舰，也不能去查别人的房间。
     */
    private suspend fun resolveRoomId(uid: Long): Long {
        val s = runCatching { dao.findByAnchor("bilibili", uid.toString()) }.getOrNull() ?: return 0L
        if (s.roomUrl.contains("live.bilibili.com")) {
            s.roomUrl.substringAfterLast('/').toLongOrNull()?.takeIf { it > 0L }?.let { return it }
        }
        val display = s.displayId.toLongOrNull() ?: return 0L
        return if (display > 0L && display != uid) display else 0L
    }

    /**
     * 只读本地历史，覆盖粉丝曲线（缓存命中时用）。
     * 读盘失败就当没有历史——曲线空着也比整页报错强。
     */
    private suspend fun overlayHistory(uid: Long, stats: ChannelStats): ChannelStats =
        withContext(Dispatchers.IO) {
            val points = runCatching { history.read(uid) }.getOrDefault(emptyList())
            stats.copy(fansHistory = points.map { FansPoint(it.dayMs, it.follower) })
        }

    /**
     * 记下今天的粉丝 / 上舰点，再把整条曲线回填。
     *
     * 同一天重复加载由 [StatsHistory.upsert] 覆盖当天那个点，不会一天冒出多个点。
     * 写盘失败只影响以后的积累，本次展示照旧——用 runCatching 兜住，别让 IO 错误
     * 变成「数据加载失败」。
     */
    private suspend fun recordHistory(uid: Long, stats: ChannelStats): ChannelStats =
        withContext(Dispatchers.IO) {
            val today = StatsHistory.dayStart(System.currentTimeMillis())
            val points = runCatching {
                val existing = history.read(uid)
                // 粉丝数取不到时上层补 0 只是「未知」占位；绝不能把 0 写进当天曲线，
                // 否则一次接口限流就在粉丝趋势图上砸出一个假跌到 0 的深坑。
                if (stats.fansCount > 0) {
                    val merged = StatsHistory.upsert(
                        existing,
                        StatsPoint(dayMs = today, follower = stats.fansCount, guards = stats.guardsCount)
                    )
                    history.write(uid, merged)
                    merged
                } else existing
            }.getOrElse {
                // 写盘失败也要把已有历史展示出来
                runCatching { history.read(uid) }.getOrDefault(emptyList())
            }
            stats.copy(fansHistory = points.map { FansPoint(it.dayMs, it.follower) })
        }

    // ── 用户互动事件分析 ────────────────────────────────────────────
    sealed interface AnalysisUi {
        data object Idle : AnalysisUi
        data class Running(
            val userId: Long,
            val percent: Int,
            val message: String,
            val rangeDays: Int
        ) : AnalysisUi
        data class Done(
            val userId: Long,
            val rangeDays: Int,
            val data: UserAnalysis,
            /** 实际提交给服务端的时间窗口，界面要把它显示出来，否则数字没有口径 */
            val fromMs: Long,
            val toMs: Long,
            /** 结果保存时刻；0 表示这次刚取回来 */
            val savedAt: Long = 0L,
            /** 直接读的本地缓存，本次没有请求服务端 */
            val fromCache: Boolean = false
        ) : AnalysisUi

        data class Failed(
            val userId: Long,
            val message: String,
            val rangeDays: Int
        ) : AnalysisUi
    }

    private val _analysis = MutableStateFlow<AnalysisUi>(AnalysisUi.Idle)
    val analysis: StateFlow<AnalysisUi> = _analysis

    private var analysisJob: kotlinx.coroutines.Job? = null

    /**
     * 原第三方数据源（danmakus 系列域名）已永久停服，官方接口不提供「按用户扫历史场次」
     * 这类数据，[analyze] / [loadRecent] 不再发请求，只把状态置为失败并说明原因。
     * 保留签名与状态类型，是因为界面（用户页）仍在调这些函数、读这些状态。
     */
    fun analyze(userId: Long, days: Int, force: Boolean = false) {
        if (userId <= 0L) return
        analysisJob?.cancel()
        _analysis.value = AnalysisUi.Failed(userId, SOURCE_GONE, days)
    }

    /**
     * 切主播 / 切时间范围时先把缓存结果亮出来。
     *
     * 分析任务动辄十几秒，不该因为「换了个 Tab 再切回来」就重跑一遍。
     * 只有当前没有对应结果时才读缓存，正在跑的任务不受影响。
     */
    fun restoreAnalysis(userId: Long, days: Int) {
        if (userId <= 0L || days <= 0) return
        val cur = _analysis.value
        if (cur is AnalysisUi.Running) return
        if (cur is AnalysisUi.Done && cur.userId == userId && cur.rangeDays == days) return
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { cache.readAnalysis(userId, days) } ?: return@launch
            if (cached.userId != userId || cached.rangeDays != days) return@launch
            val now = _analysis.value
            if (now is AnalysisUi.Running) return@launch
            if (now is AnalysisUi.Done && now.userId == userId && now.rangeDays == days) return@launch
            _analysis.value = AnalysisUi.Done(
                userId, days, cached.data, cached.fromMs, cached.toMs,
                savedAt = cached.savedAt, fromCache = true
            )
        }
    }

    fun cancelAnalysis() {
        analysisJob?.cancel()
        _analysis.value = AnalysisUi.Idle
    }

    fun clearAnalysis() {
        analysisJob?.cancel()
        _analysis.value = AnalysisUi.Idle
        _recent.value = RecentUi.Idle
    }

    // ── 最近的互动（逐条记录，按时间倒序） ──────────────────────────
    sealed interface RecentUi {
        data object Idle : RecentUi
        data class Loading(val userId: Long) : RecentUi
        data class Done(val userId: Long, val events: List<UserEvent>) : RecentUi
        data class Failed(val userId: Long, val message: String) : RecentUi
    }

    private val _recent = MutableStateFlow<RecentUi>(RecentUi.Idle)
    val recent: StateFlow<RecentUi> = _recent

    private var recentJob: kotlinx.coroutines.Job? = null

    /**
     * 拉取该用户最近的互动记录。
     *
     * 数据源已停服，不再发请求：直接给失败态并写明原因，界面用同一套占位文案。
     * 保留签名是因为用户页仍在调它。
     */
    fun loadRecent(userId: Long) {
        if (userId <= 0L) return
        recentJob?.cancel()
        _recent.value = RecentUi.Failed(userId, SOURCE_GONE)
    }

    /**
     * 把「近 N 天」换算成服务端要的毫秒时间戳。
     *
     * days <= 0 表示「全部」。服务端对时间范围有下限：startTime=0 或 2019 年会直接返回
     * 「无效的日期范围」（2020-01-01 起可用）。所以这里用滚动的约 5.7 年窗口，
     * 既覆盖了绝大部分历史，也不会随着时间推移撞上那条边界。
     */
    internal fun rangeOf(days: Int): Pair<Long, Long> = analysisRange(days)

    private fun Throwable.userMessage(): String = when (this) {
        is BiliApiException -> message ?: "请求失败"
        else -> message?.takeIf { it.isNotBlank() } ?: "网络请求失败，请稍后重试"
    }
}

/** 分析结果必须与当前输入框里的 UID 和时间范围一致，不能把旧用户的数据挂到新输入下。 */
internal fun StatsViewModel.AnalysisUi.belongsTo(userId: Long, rangeDays: Int): Boolean = when (this) {
    StatsViewModel.AnalysisUi.Idle -> true
    is StatsViewModel.AnalysisUi.Running -> this.userId == userId && this.rangeDays == rangeDays
    is StatsViewModel.AnalysisUi.Done -> this.userId == userId && this.rangeDays == rangeDays
    is StatsViewModel.AnalysisUi.Failed -> this.userId == userId && this.rangeDays == rangeDays
}

internal fun StatsViewModel.RecentUi.belongsTo(userId: Long): Boolean = when (this) {
    StatsViewModel.RecentUi.Idle -> true
    is StatsViewModel.RecentUi.Loading -> this.userId == userId
    is StatsViewModel.RecentUi.Done -> this.userId == userId
    is StatsViewModel.RecentUi.Failed -> this.userId == userId
}
