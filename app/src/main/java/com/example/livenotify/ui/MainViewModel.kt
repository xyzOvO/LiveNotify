package com.example.livenotify.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.example.livenotify.util.BackupFormat
import com.example.livenotify.util.DouyinCookieCapture
import com.example.livenotify.util.ShareText
import com.example.livenotify.Graph
import com.example.livenotify.R
import com.example.livenotify.data.EasterEggs
import com.example.livenotify.data.GroupEntity
import com.example.livenotify.data.Settings
import com.example.livenotify.data.StreamerEntity
import com.example.livenotify.monitor.MonitorEngine
import com.example.livenotify.monitor.MonitorService
import com.example.livenotify.monitor.NotificationHelper
import com.example.livenotify.monitor.resumeBaseline
import com.example.livenotify.BuildConfig
import com.example.livenotify.platform.DouyinPlatform
import com.example.livenotify.platform.LiveState
import com.example.livenotify.platform.Outcome
import com.example.livenotify.platform.PlatformRegistry
import com.example.livenotify.net.describeNetworkError
import com.example.livenotify.net.describeNetworkMessage
import com.example.livenotify.update.ApkDownloader
import com.example.livenotify.update.ApkInstaller
import com.example.livenotify.update.ReleaseInfo
import com.example.livenotify.update.UpdateApi
import com.example.livenotify.update.UpdateSchedule
import com.example.livenotify.update.UpdateSharer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "MainViewModel"

/**
 * 添加流程里「解析」这一步的三种失败原因。
 *
 * 以前三种都被报成「解析失败，未能在该链接/号码中取到主播标识」，用户分不清
 * 到底是平台没认出来、号码输错了，还是单纯断网了。
 */
internal enum class ResolveFailure {
    /** 链接 / 号码里看不出属于哪个平台 */
    UNKNOWN_PLATFORM,

    /** 平台认出来了，但这个号码或链接里没有主播标识（房间不存在 / 输错） */
    NO_ANCHOR,

    /** 解析过程中网络或接口异常，稍后重试即可 */
    NETWORK
}

/** 解析失败文案的唯一来源；抽成纯函数便于单测，不在 UI 里散落字面量 */
internal fun resolveFailureMessage(kind: ResolveFailure): String = when (kind) {
    ResolveFailure.UNKNOWN_PLATFORM -> "没看出这是哪个平台，试试粘贴完整直播链接"
    ResolveFailure.NO_ANCHOR -> "这个号码或链接里没找到主播，请检查是否输错"
    ResolveFailure.NETWORK -> "网络不通，稍后重试"
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val dao = Graph.db.streamerDao()
    private val groupDao = Graph.db.groupDao()
    val sessionDao = Graph.db.liveSessionDao()

    init {
        // 启动时清理 90 天前的历史会话，避免长期运行后无限增长
        // （另有每轮检测也按 6h 节流清理，见 MonitorEngine 的 HistoryCleanup）
        viewModelScope.launch {
            runCatching {
                sessionDao.deleteOlderThan(System.currentTimeMillis() - com.example.livenotify.monitor.HistoryCleanup.RETENTION_MS)
            }
        }
    }

    // 分组展示用：按 group 排序。后台检测与常驻通知都只读 enabled，不受展示排序影响。
    val streamers: StateFlow<List<StreamerEntity>> = dao.observeAllGrouped()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 所有分组名，供分组管理与「移动到」目标列表。
     *
     * 以 [GroupEntity] 名册为准（这样才能有「还没有成员的空分组」），
     * 再并上主播行里实际出现的组名：从旧备份恢复、或从老版本升级上来时，
     * 名册可能来不及补录，兜底保证「有成员就一定看得见这个组」。
     * 顺序：名册顺序在前，仅在数据里出现的排在后面。
     */
    val groups: StateFlow<List<String>> = combine(
        groupDao.observeAll().map { list -> list.map { it.name } },
        dao.observeGroups()
    ) { registered, actual ->
        registered + actual.filter { it !in registered }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lastCheckedAt: StateFlow<Long> = streamers
        .map { it.maxOfOrNull { s -> s.lastCheckedAt } ?: 0L }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val settings: StateFlow<Settings> = Graph.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings())

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast

    /** 渠道被重建后自增，让设置页重新读系统的真实声音状态（否则那行说明会停在旧值） */
    private val _alertRev = MutableStateFlow(0)
    val alertRev: StateFlow<Int> = _alertRev

    /** 下拉刷新 / 立即检测的进行中状态 */
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    fun consumeToast() { _toast.value = null }

    /** 供 UI 层主动提示（例如复制链接成功） */
    fun notify(message: String) { _toast.value = message }

    /** 关注问候：添加命中配置的主播后弹一次 */
    private val _egg = MutableStateFlow<EasterEggs.Egg?>(null)
    val egg: StateFlow<EasterEggs.Egg?> = _egg

    fun consumeEgg() { _egg.value = null }

    sealed interface AddResult {
        data class Success(val nickname: String) : AddResult
        data class Error(val message: String) : AddResult

        /**
         * 已解析出平台和主播信息，但**还没落库**——等用户在确认弹窗里点「确认添加」。
         * 这一步不动任何本地数据，用户发现粘错了可以直接返回修改。
         */
        data class Ready(
            val entity: StreamerEntity,
            val platformName: String,
            /** 平台内的展示 ID：B 站是 UID，抖音是抖音号，斗鱼 / 虎牙是房间号 */
            val displayId: String,
            /** 与 displayId 不同时才单独列出的房间号（B 站的 UID 和房间号是两回事） */
            val roomNo: String?,
            val isLive: Boolean,
            val liveTitle: String
        ) : AddResult
    }

    /**
     * 第一步：解析输入并拉一次主播信息，**只返回候选、不写库**。
     *
     * 以前一步到位直接落库，粘错链接就会悄悄关注一个不认识的人；
     * 拆成「识别 → 确认」两步，用户能在写库前看清要关注的是谁。
     */
    suspend fun resolve(raw: String, forcePlatformId: String?): AddResult {
        // 分享文案常带中文（「【xx的直播间】https://...」），先提取出链接/房间号
        val input = ShareText.extract(raw)
        val platform = forcePlatformId?.let { PlatformRegistry.get(it) }
            ?: PlatformRegistry.detect(input)
            ?: return AddResult.Error(resolveFailureMessage(ResolveFailure.UNKNOWN_PLATFORM))

        // 添加流程不经过监控引擎，需先同步最新 Cookie，避免使用进程启动时的空值/旧值。
        if (platform.id == DouyinPlatform.id) {
            DouyinPlatform.cookie = Graph.settings.current().douyinCookie
        }

        // 三种失败各说各的：认不出平台 / 号码里没有主播 / 网络不通
        val anchorId = try {
            platform.resolve(input)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "resolve failed for ${platform.id}: ${t.message}")
            return AddResult.Error(resolveFailureMessage(ResolveFailure.NETWORK))
        } ?: return AddResult.Error(resolveFailureMessage(ResolveFailure.NO_ANCHOR))

        if (dao.findByAnchor(platform.id, anchorId) != null) {
            return AddResult.Error("该主播已在关注列表中")
        }

        val outcome = try {
            platform.fetch(listOf(anchorId))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            null
        }?.firstOrNull() ?: return AddResult.Error("获取主播信息失败，请检查网络后重试")

        val snap = when (outcome) {
            is Outcome.Ok -> outcome.snapshot
            is Outcome.Missing -> return AddResult.Error(outcome.reason)
            is Outcome.Failed -> return AddResult.Error(outcome.reason)
        }

        val entity = StreamerEntity(
            platformId = platform.id,
            anchorId = anchorId,
            displayId = snap.displayId,
            nickname = snap.nickname,
            avatarUrl = snap.avatarUrl,
            title = snap.title,
            roomUrl = snap.roomUrl,
            // 平台附注（B 站短号 / 斗鱼分区 / 轮播中）添加时就带上，
            // 否则要等下一轮轮询写入，后台检测关闭或检测被跳过时甚至永远不显示。
            note = snap.note?.takeIf { it.isNotBlank() } ?: "",
            isLive = snap.state == LiveState.LIVE,
            liveStreak = if (snap.state == LiveState.LIVE) 1 else 0,
            liveStartAt = if (snap.state == LiveState.LIVE) snap.liveStartAt else 0L,
            // 部分平台（斗鱼）未开播也会返回上一场的开播时刻，添加时即写入，列表可直接显示「上次开播」
            lastLiveStartAt = snap.liveStartAt,
            lastCheckedAt = System.currentTimeMillis()
        )
        // B 站的 UID 与房间号是两个号：房间号从 roomUrl 末段取，和 displayId 相同就不重复展示
        val roomNo = snap.roomUrl.substringAfterLast('/')
            .substringBefore('?')
            .takeIf { it.isNotBlank() && it.all(Char::isDigit) && it != snap.displayId }
        return AddResult.Ready(
            entity = entity,
            platformName = platform.displayName,
            displayId = snap.displayId,
            roomNo = roomNo,
            isLive = snap.state == LiveState.LIVE,
            liveTitle = snap.title
        )
    }

    /** 第二步：用户确认后才真正落库。这里再查一次重，防止确认期间别处已经加过 */
    suspend fun confirmAdd(entity: StreamerEntity): AddResult {
        // 写库与后台检测的整行写回必须互斥，否则新加主播的 group/enabled 可能被旧快照覆盖
        val fresh = Graph.engine.withMonitorLock {
            if (dao.findByAnchor(entity.platformId, entity.anchorId) != null) {
                return@withMonitorLock null
            }
            val f = entity.copy(lastCheckedAt = System.currentTimeMillis())
            if (dao.insert(f) == -1L) null else f
        } ?: return AddResult.Error("该主播已在关注列表中")
        val monitoring = settings.value.monitorEnabled
        // start 只代表「调起服务」没抛异常，返回值 false 时必须说清楚，不能算作添加成功
        var started = false
        if (monitoring) {
            started = MonitorService.start(getApplication())
            // 常驻通知里的「共 N 位」要立刻跟上，否则要等下一轮轮询才变
            MonitorService.refresh(getApplication())
        }
        // 监控关闭时得说清楚，否则用户会以为加上了就会自动提醒
        _toast.value = when {
            !monitoring -> "已关注 ${fresh.nickname}，但后台检测已关闭，不会自动提醒"
            !started -> "已关注 ${fresh.nickname}，但后台检测没能启动，请检查自启动/后台运行权限"
            else -> "已关注 ${fresh.nickname}"
        }
        // 命中配置就排队弹一句，落款用接口返回的真实昵称
        EasterEggs.find(fresh.platformId, fresh.anchorId, fresh.displayId, fresh.nickname)?.let { hit ->
            _egg.value = hit.copy(nickname = fresh.nickname)
        }
        // 监控关闭时上面没走 refresh，这里补一次让桌面小组件仍跟上（读库已是最新）
        if (!monitoring) WidgetUpdater.requestRefresh(getApplication())
        return AddResult.Success(fresh.nickname)
    }

    // ── 关注列表备份 / 恢复 ─────────────────────────────────────────

    /** 导出用的 JSON 字符串。只含平台/主播 ID、暂停状态与白名单设置 */
    suspend fun exportBackup(): String {
        val all = dao.observeAll().first()
        val s = Graph.settings.current()
        return BackupFormat.encode(BackupFormat.snapshotOf(all, s, System.currentTimeMillis()))
    }

    /** 导入结果：逐条处理，单条失败不影响其余条目 */
    data class ImportReport(
        val added: Int,
        val skipped: Int,
        val failed: List<String>,
        /** 写库阶段失败、整批回滚，此时 added 一定是 0 */
        val rolledBack: Boolean = false
    )

    /**
     * 导入备份。不直接把 JSON 字段塞进数据库——那会把旧设备的开播状态、
     * 已通知场次一起带过来，下一轮轮询就可能补推一条过期提醒。
     *
     * 每条都重新向平台取一次快照，再用 resumeBaseline 初始化通知基准；
     * 已存在的主播保持原样（含用户后来改过的暂停状态），只计入 skipped。
     */
    suspend fun importBackup(text: String): ImportReport {
        val data = try {
            BackupFormat.decode(text)
        } catch (t: Throwable) {
            return ImportReport(0, 0, listOf(t.message?.let(::describeNetworkMessage) ?: "备份文件无法解析"))
        }
        var added = 0
        var skipped = 0
        val failed = ArrayList<String>()
        val pending = ArrayList<StreamerEntity>()
        for (e in data.entries) {
            val platform = PlatformRegistry.get(e.platformId)
            if (platform == null) {
                failed.add("未知平台 ${e.platformId} · ${e.anchorId}")
                continue
            }
            if (dao.findByAnchor(e.platformId, e.anchorId) != null) {
                skipped++
                continue
            }
            if (platform.id == DouyinPlatform.id) {
                DouyinPlatform.cookie = Graph.settings.current().douyinCookie
            }
            val outcome = try {
                platform.fetch(listOf(e.anchorId))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                null
            }?.firstOrNull()
            val snap = when (outcome) {
                is Outcome.Ok -> outcome.snapshot
                is Outcome.Missing -> {
                    failed.add("${platform.displayName} ${e.anchorId}：${outcome.reason}")
                    continue
                }
                is Outcome.Failed -> {
                    failed.add("${platform.displayName} ${e.anchorId}：${outcome.reason}")
                    continue
                }
                null -> {
                    failed.add("${platform.displayName} ${e.anchorId}：获取失败")
                    continue
                }
            }
            // 用平台刚返回的真实信息建行，不走解析链；通知基准对齐当前场次
            val fresh = StreamerEntity(
                platformId = platform.id,
                anchorId = e.anchorId,
                nickname = snap.nickname.ifBlank { e.anchorId },
                roomUrl = snap.roomUrl,
                group = normalizeGroupName(e.group) ?: ""
            )
            val entity = resumeBaseline(fresh, snap, System.currentTimeMillis(), enabled = e.enabled)
            pending.add(entity)
        }

        // 设置和主播库是两个存储，没法塞进同一个 Room 事务。
        // 顺序改为「先写设置（已合并成一次原子 DataStore edit），再写主播库」：
        //   - 设置写失败 → 直接返回，一颗主播都没动；
        //   - 主播库写失败 → 把设置恢复成导入前的快照，两边都回到「什么都没发生」。
        // 这样无论哪边失败，用户看到的「已回滚」才是真的。
        val beforePrefs = BackupFormat.snapshotOf(emptyList(), Graph.settings.current(), 0L).prefs
        // 只在「写设置之后、写库成功之前」需要补偿。写库完成就翻成 false，
        // 避免后面 MonitorService 那几步抛异常时误把设置恢复回去。
        var needRestore = false
        try {
            data.prefs.applyTo(Graph.settings)
            needRestore = true
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return ImportReport(
                added = 0,
                skipped = skipped,
                failed = failed + "恢复分组与白名单设置失败：${t.message?.let(::describeNetworkMessage) ?: "未知错误"}（未新增任何主播）",
                rolledBack = true
            )
        }

        suspend fun restorePrefs(reason: String) {
            if (!needRestore) return
            try {
                // 取消中的协程默认会拒绝挂起，必须用 NonCancellable 才能真正把设置写回去。
                withContext(NonCancellable) { beforePrefs.applyTo(Graph.settings) }
                needRestore = false
            } catch (t: Throwable) {
                // 补偿失败不能静默吞：日志留痕，UI 也把「设置未回滚」说清楚。
                Log.e(TAG, "restore prefs after backup import failed ($reason)", t)
                _toast.value = "导入失败，且设置回滚未成功，请检查后重试"
            }
        }

        // 取不到快照的主播在上一阶段已明确跳过并记录了原因，本来就不该进这次写入。
        if (pending.isNotEmpty()) {
            try {
                editStreamers {
                    // insertAll（主播）本身是一条 Room 事务，但 groupDao.insert 是逐条独立事务；
                    // 必须用 withTransaction 把两边包起来，分组中途失败才会连主播一起回滚。
                    Graph.db.withTransaction {
                        dao.insertAll(pending)
                        // 备份里带的分组名要补进名册，否则恢复后这些组只能靠「实际出现的组」兜底，
                        // 一旦组内主播被移走，该组就会凭空消失。
                        var order = groupDao.maxSortOrder()
                        pending.map { it.group }
                            .filter { it.isNotEmpty() }
                            .distinct()
                            .forEach { groupDao.insert(GroupEntity(it, ++order)) }
                    }
                }
                needRestore = false // 主播+分组已落库，成功路径不补偿
                added = pending.size
            } catch (ce: CancellationException) {
                restorePrefs("cancelled")
                throw ce
            } catch (t: Throwable) {
                // 主播库整体回滚了，把设置也恢复回去，保持「什么都没发生」
                restorePrefs("database write failed")
                return ImportReport(
                    added = 0,
                    skipped = skipped,
                    failed = failed + "写入本地数据库失败，已回滚（未新增任何主播）",
                    rolledBack = true
                )
            }
        }

        // pending 为空时没有写库动作：设置已成功写入，保留即可（设置本身就是导入内容）。

        if (added > 0) {
            MonitorService.refreshIfRunning(getApplication())
            if (Graph.settings.current().monitorEnabled) MonitorService.start(getApplication())
        }
        return ImportReport(added, skipped, failed)
    }

    // ── 关注分组 ───────────────────────────────────────────────

    /** 校验分组名：去掉首尾空白，禁止过长（避免 UI 溢出）与纯空白名 */
    fun normalizeGroupName(raw: String): String? {
        val name = raw.trim()
        return when {
            name.isEmpty() || name.length > 24 -> null
            else -> name
        }
    }

    /**
     * 所有「改写主播行」的 UI 操作都走这里，与后台检测的整行写回互斥。
     * 不这样做的话：后台 runOnce 读快照在前、写回在后，中间用户暂停/改分组，
     * 写回会把 enabled / group 冲成旧值（暂停失效、分组丢失）。
     */
    private suspend fun <T> editStreamers(block: suspend () -> T): T =
        Graph.engine.withMonitorLock { block() }

    /** 把某位主播移到分组；group 传空串表示「未分组」 */
    fun setGroup(s: StreamerEntity, group: String) = viewModelScope.launch {
        editStreamers {
            // 目标组可能是从旧备份里带出来的、名册里还没有，补一条免得分组页看不到它
            if (group.isNotEmpty()) groupDao.insert(GroupEntity(group, groupDao.maxSortOrder() + 1))
            dao.setGroup(s.id, group)
        }
    }

    /**
     * 新建分组并（可选）把某位主播移进去。
     * 组名已存在时直接复用，不报错——用户从「移动到…→新建」进来时可能手输已有名字。
     * 返回规范化后的组名，null 表示名字非法。
     *
     * 必须写名册表：分组不再是「主播行上的字段」，空组也要能独立存在，
     * 否则用户新建完一返回列表，这个组就消失了（这就是之前的 bug）。
     */
    suspend fun createGroup(raw: String, moveStreamer: StreamerEntity? = null): String? {
        val name = normalizeGroupName(raw) ?: return null
        groupDao.insert(GroupEntity(name, groupDao.maxSortOrder() + 1))
        if (moveStreamer != null) editStreamers { dao.setGroup(moveStreamer.id, name) }
        return name
    }

    /** 重命名分组：组内所有主播改到新名。目标名非法或与其它组重名时不改，返回失败原因。 */
    suspend fun renameGroup(oldName: String, rawNew: String): String? {
        val newName = normalizeGroupName(rawNew)
            ?: return "分组名不能为空，且不超过 24 个字"
        if (newName == oldName) return null
        if (groupDao.listAll().any { it.name == newName }) return "已有同名分组"
        groupDao.rename(oldName, newName)
        editStreamers { dao.renameGroup(oldName, newName) }
        return null
    }

    /** 删除分组：组内主播回落「未分组」，不删主播本身 */
    fun deleteGroup(name: String) = viewModelScope.launch {
        groupDao.delete(name)
        editStreamers { dao.clearGroup(name) }
    }

    fun remove(s: StreamerEntity) = viewModelScope.launch {
        val ctx = getApplication<Application>()
        editStreamers { dao.deleteById(s.id) }
        // 删掉的关注不该还在通知栏挂着上一场的提醒：按已落库的场次反推通知 id 再撤掉
        NotificationHelper.cancelLiveNotification(ctx, s.id, s.lastNotifiedLiveStart)
        NotificationHelper.cancelTitleNotification(ctx, s.id, s.lastNotifiedLiveStart)
        MonitorService.refreshIfRunning(ctx)
    }

    /**
     * 暂停 / 恢复某位主播的关注。返回 null 表示成功，否则是可直接展示的失败原因。
     *
     * 暂停只改 enabled：引擎用 listEnabled() 取数，自然不会再检测它；卡片本身仍在
     * observeAll() 里，不会消失。同时清掉「直播中」这类会误导的旧状态。
     *
     * 恢复比较讲究：暂停期间主播可能下播又重开，若直接把 enabled 置回 true，
     * LiveTransition 会因为场次 key 变化判定「新场次」而立刻推一条过期提醒。
     * 所以先拉一次当前快照作为基准，并把当前场次记为「已通知」，再恢复监控。
     * 拉取失败就不恢复，宁可让用户重试，也不制造误报。
     */
    suspend fun setStreamerEnabled(s: StreamerEntity, enabled: Boolean): String? {
        if (!enabled) {
            // 与后台整行写回互斥，否则暂停后若正卡在「读快照→写回」之间，enabled 会被冲回 true
            editStreamers {
                dao.update(
                    s.copy(
                        enabled = false,
                        isLive = false,
                        liveStreak = 0,
                        liveStartAt = 0L
                    )
                )
            }
            // 暂停 = 不再提醒：这场已经推出去的开播提醒也从通知栏撤掉
            val ctx = getApplication<Application>()
            NotificationHelper.cancelLiveNotification(ctx, s.id, s.lastNotifiedLiveStart)
            NotificationHelper.cancelTitleNotification(ctx, s.id, s.lastNotifiedLiveStart)
            MonitorService.refreshIfRunning(ctx)
            return null
        }

        val platform = PlatformRegistry.get(s.platformId)
            ?: return "找不到该主播的平台配置，无法恢复"
        if (platform.id == DouyinPlatform.id) {
            DouyinPlatform.cookie = Graph.settings.current().douyinCookie
        }
        val outcome = try {
            platform.fetch(listOf(s.anchorId))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            null
        }?.firstOrNull() ?: return "获取直播状态失败，请检查网络后再恢复"

        val snap = when (outcome) {
            is Outcome.Ok -> outcome.snapshot
            is Outcome.Missing -> return outcome.reason
            is Outcome.Failed -> return outcome.reason
        }
        val now = System.currentTimeMillis()
        editStreamers { dao.update(resumeBaseline(s, snap, now)) }
        MonitorService.refreshIfRunning(getApplication())
        return null
    }

    /**
     * 撤销移除：重新插入一行。
     * 用新 id（copy(id = 0)）而不是沿用旧 id——旧行可能已被复用，且唯一索引冲突时 insert 会静默忽略，
     * 用新 id 至少能保证「没加过就恢复成功」。
     */
    fun restore(s: StreamerEntity) = viewModelScope.launch {
        val ok = editStreamers { dao.insert(s.copy(id = 0)) != -1L }
        if (ok) {
            MonitorService.refreshIfRunning(getApplication())
        } else {
            // 插入被唯一索引挡下 = 撤销期间这位主播已经被别处重新加回来了，别让 UI 静默无反应
            _toast.value = "该主播已在关注列表中"
        }
    }

    fun setMonitorEnabled(enabled: Boolean) = viewModelScope.launch {
        Graph.settings.setMonitorEnabled(enabled)
        if (!enabled) {
            MonitorService.stop(getApplication())
            return@launch
        }
        // 启动失败（后台启动受限 / 通知权限被关）必须说出来，否则用户以为在监控
        if (!MonitorService.start(getApplication())) {
            _toast.value = "后台检测启动失败：请允许自启动 / 后台运行后重试"
        }
    }

    /** 服务的真实运行状态，界面用它显示「监控中」（设置项开着不等于服务在跑） */
    val monitorRunning: StateFlow<Boolean> = MonitorService.running

    /**
     * 回到前台时补一次：服务可能被系统或 ROM 回收，界面要反映真实状态，
     * 设置里开着却没跑就顺手重新拉起。
     */
    fun ensureMonitorRunning() {
        if (!settings.value.monitorEnabled) return
        if (MonitorService.running.value) return
        if (!MonitorService.start(getApplication())) {
            _toast.value = "后台检测启动失败：请允许自启动 / 后台运行"
        }
    }

    /** 立即跑一轮（不依赖服务状态） */
    fun checkNow() = viewModelScope.launch {
        if (_refreshing.value) return@launch
        _refreshing.value = true
        try {
            val r = Graph.engine.runOnce()
            _toast.value = when (r.skip) {
                MonitorEngine.SkipReason.NO_NETWORK ->
                    "有 ${r.total} 位主播，当前没有可用网络，本轮已跳过"
                MonitorEngine.SkipReason.WIFI_ONLY ->
                    "有 ${r.total} 位主播，当前不是 Wi-Fi，本轮已跳过"
                null -> when {
                    r.total == 0 -> "暂无关注的主播"
                    else -> buildString {
                        append("已检测 ${r.checked} 位")
                        if (r.errors > 0) append("，${r.errors} 项异常")
                        if (r.pending > 0) append("，${r.pending} 条提醒待补发")
                        if (r.errors == 0 && r.pending == 0) append("，一切正常")
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            _toast.value = "检测失败：${describeNetworkError(t)}"
        } finally {
            _refreshing.value = false
            // 手动检测不走服务循环，这里顺手把常驻通知的时间戳刷掉
            MonitorService.refreshIfRunning(getApplication())
        }
    }

    fun openRoom(s: StreamerEntity) {
        val ctx = getApplication<Application>()
        runCatching {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(s.roomUrl))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun setPollInterval(sec: Int) = viewModelScope.launch { Graph.settings.setPollInterval(sec) }
    fun setMobileFactor(f: Int) = viewModelScope.launch { Graph.settings.setMobileFactor(f) }

    /** 切换检测档位（省电/默认/激进）：四项检测参数一次写完 */
    fun setPreset(p: MonitorPreset) = viewModelScope.launch {
        Graph.settings.setDetectProfile(
            intervalSec = p.intervalSec,
            mobileFactor = p.mobileFactor,
            confirmTimes = p.confirmTimes,
            cooldownMin = p.cooldownMin
        )
        notify("已切换到「${p.label}」：${p.hint}")
    }
    fun setWifiOnly(v: Boolean) = viewModelScope.launch { Graph.settings.setWifiOnly(v) }
    fun setQuiet(enabled: Boolean, start: Int, end: Int, noNotify: Boolean) =
        viewModelScope.launch { Graph.settings.setQuiet(enabled, start, end, noNotify) }
    fun setConfirmTimes(n: Int) = viewModelScope.launch { Graph.settings.setConfirmTimes(n) }
    fun setCooldownMin(n: Int) = viewModelScope.launch { Graph.settings.setCooldownMin(n) }
    // ── 应用内更新 ────────────────────────────────────────────
    sealed interface UpdateState {
        object Idle : UpdateState
        object Checking : UpdateState
        object UpToDate : UpdateState

        /** downloading=true 时展示进度；done/total 用于「3.1 MB / 8.4 MB」 */
        data class Available(
            val info: ReleaseInfo,
            val downloading: Boolean = false,
            val percent: Int = 0,
            val doneBytes: Long = 0L,
            val totalBytes: Long = 0L
        ) : UpdateState

        /** 失败也保留 info，用户才能原地重试；[failure] 决定给「重试」还是「去备份」 */
        data class Failed(
            val message: String,
            val info: ReleaseInfo? = null,
            val failure: UpdateFailure = UpdateFailure.Unknown
        ) : UpdateState
    }

    /**
     * 更新失败分类。
     * [retryable] 决定界面给不给「重试」——签名不一致重试一百次也一样装不上。
     */
    enum class UpdateFailure(val retryable: Boolean) {
        /** 断网、HTTP 错误、连接中断 */
        Network(true),

        /** 下载完整性（hash 不符）或安装包解析失败 */
        Checksum(true),

        /** 写文件失败（存储空间 / 权限） */
        Storage(true),

        /** 签名不一致或读不到签名：只能卸载重装，重试无意义 */
        Signature(false),

        /** 下错附件 / 版本不对 / 系统里没有安装器 */
        Version(false),

        /** 未授权「安装未知应用」，授权后重试即可 */
        InstallPermission(true),

        Unknown(true)
    }

    private val _update = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val update: StateFlow<UpdateState> = _update

    private val updateLimiter = com.example.livenotify.net.RateLimiter(5_000L)

    /**
     * 「以后再说」不只是关掉当前弹窗：把版本记下来，之后自动检查到这个版本不再打扰。
     * 手动点「检查更新」仍会正常显示，用户改主意时随时能升。
     *
     * 普通失败关闭时**不**记版本：用户只是暂时不装，下次启动该提醒还是要提醒。
     * 但签名不一致是个例外——不卸载就永远装不上，反复弹只会变成骚扰，直接按「不再提醒」处理。
     */
    fun dismissUpdate() {
        val info = when (val st = _update.value) {
            is UpdateState.Available -> st.info
            is UpdateState.Failed -> st.info.takeIf { st.failure == UpdateFailure.Signature }
            else -> null
        }
        _update.value = UpdateState.Idle
        if (info != null) {
            viewModelScope.launch { Graph.settings.setIgnoredVersionCode(info.versionCode) }
        }
    }

    /** 手动检查更新：无论结果如何都给提示。不受自动检查的 24 小时间隔限制 */
    fun checkUpdate() = viewModelScope.launch {
        val s = _update.value
        if (s is UpdateState.Checking) return@launch
        if (s is UpdateState.Available && s.downloading) return@launch
        _update.value = UpdateState.Checking
        val info = UpdateApi.latest()
        _update.value = when {
            info == null -> UpdateState.Failed("检查更新失败，请检查网络后重试")
            else -> {
                // 手动查也算「查过了」，避免刚查完重启又被自动检查打一次接口
                Graph.settings.setLastUpdateCheckAt(System.currentTimeMillis())
                if (info.versionCode > BuildConfig.VERSION_CODE.toLong()) UpdateState.Available(info)
                else UpdateState.UpToDate
            }
        }
    }

    /** 启动时自动检查：默认 24 小时内只查一次，没更新就静默，有更新才提示 */
    private var autoChecked = false

    fun autoCheckUpdate() = viewModelScope.launch {
        if (autoChecked) return@launch
        autoChecked = true
        val settings = Graph.settings.current()
        if (!settings.autoUpdateCheck) return@launch
        // 距上次检查不足 24 小时直接跳过：不然每次冷启动都要打一次 GitHub 接口
        if (!UpdateSchedule.shouldAutoCheck(settings.lastUpdateCheckAt, System.currentTimeMillis())) {
            return@launch
        }
        // 用户已经手动查过（或正在下载）就不要用自动检查的结果覆盖
        if (_update.value !is UpdateState.Idle) return@launch
        // 请求失败不记时间，下次启动还能再试
        val info = UpdateApi.latest() ?: return@launch
        Graph.settings.setLastUpdateCheckAt(System.currentTimeMillis())
        // 点过「以后再说」的版本不再自动弹，免得每次启动都拦一次
        if (info.versionCode == Graph.settings.current().ignoredVersionCode) return@launch
        if (info.versionCode > BuildConfig.VERSION_CODE.toLong()) {
            _update.value = UpdateState.Available(info)
        }
    }

    // ── 分享下载链接 ──────────────────────────────────────────

    /** 分享请求进行中：防止连点拉出多个系统分享面板 / 多次请求服务器 */
    private val _shareBusy = MutableStateFlow(false)
    val shareBusy: StateFlow<Boolean> = _shareBusy

    /**
     * 取一份可用于分享的版本信息。
     *
     * 优先复用已经拿到的检查结果（包括正在下载的那条），这样分享**不会**多打一次接口、
     * 也不会打断下载；只有从没查过时才按需请求一次。
     */
    private suspend fun latestForShare(): ReleaseInfo? =
        when (val st = _update.value) {
            is UpdateState.Available -> st.info
            is UpdateState.Failed -> st.info
            else -> UpdateApi.latest()
        }

    /** 拉起系统分享面板；面板打不开时退回复制链接 */
    fun shareLatest(context: Context) = viewModelScope.launch {
        if (_shareBusy.value) return@launch
        _shareBusy.value = true
        try {
            val info = latestForShare() ?: run {
                notify("暂时无法获取下载链接，请检查网络后重试")
                return@launch
            }
            val text = UpdateSharer.shareText(
                info = info,
                appName = getApplication<Application>().getString(R.string.app_name)
            )
            if (text == null) {
                notify("下载地址无效，已停止分享")
                return@launch
            }
            if (!UpdateSharer.share(context, text)) {
                // 设备上没有能接收纯文本的应用：至少让用户能把链接复制出去
                if (UpdateSharer.copy(context, info.apkUrl)) notify("无法打开分享面板，下载链接已复制")
                else notify("无法打开分享面板，请稍后重试")
            }
        } finally {
            _shareBusy.value = false
        }
    }

    /** 复制最新版本的公开下载地址 */
    fun copyDownloadUrl(context: Context) = viewModelScope.launch {
        if (_shareBusy.value) return@launch
        _shareBusy.value = true
        try {
            val info = latestForShare() ?: run {
                notify("暂时无法获取下载链接，请检查网络后重试")
                return@launch
            }
            if (!UpdateSharer.isHttps(info.apkUrl)) {
                notify("下载地址无效，已停止复制")
                return@launch
            }
            if (UpdateSharer.copy(context, info.apkUrl)) notify("下载链接已复制")
            else notify("复制失败，请稍后重试")
        } finally {
            _shareBusy.value = false
        }
    }

    /** 正在下载的任务与底层连接：取消时要同时断掉协程和 socket 读 */
    private var downloadJob: kotlinx.coroutines.Job? = null

    @Volatile
    private var downloadCall: okhttp3.Call? = null

    /** 下载新版本并拉起系统安装界面 */
    fun downloadUpdate(info: ReleaseInfo) = viewModelScope.launch {
        // 已经有一个在跑（含连续点「重试」）就不再起第二个
        if (downloadJob?.isActive == true) return@launch
        downloadJob = coroutineContext[kotlinx.coroutines.Job]
        _update.value = UpdateState.Available(info, downloading = true, percent = 0)
        val file = when (val r = ApkDownloader.download(
            getApplication(), info.apkUrl, info.versionName, info.sha256,
            onCall = { downloadCall = it }
        ) { p ->
            _update.value = UpdateState.Available(
                info = info,
                downloading = true,
                percent = p.percent,
                doneBytes = p.doneBytes,
                totalBytes = p.totalBytes
            )
        }) {
            is ApkDownloader.DownloadResult.Failed -> {
                _update.value = UpdateState.Failed(
                    message = r.reason,
                    info = info,
                    failure = when (r.failure) {
                        ApkDownloader.Failure.Network -> UpdateFailure.Network
                        ApkDownloader.Failure.Checksum -> UpdateFailure.Checksum
                        ApkDownloader.Failure.Storage -> UpdateFailure.Storage
                    }
                )
                return@launch
            }
            is ApkDownloader.DownloadResult.Ok -> r.file
        }
        // 包名 / 签名 / 版本一次校验到位；坏包要删掉，否则下次点「重试」还会复用同一个坏文件
        when (val checked = ApkInstaller.check(getApplication(), file, info.versionCode)) {
            is ApkInstaller.ApkCheck.Rejected -> {
                runCatching { file.delete() }
                _update.value = UpdateState.Failed(
                    message = checked.reason,
                    info = info,
                    failure = when (checked.failure) {
                        ApkInstaller.CheckFailure.SignatureMismatch,
                        ApkInstaller.CheckFailure.MissingSignature -> UpdateFailure.Signature
                        ApkInstaller.CheckFailure.MissingFile,
                        ApkInstaller.CheckFailure.BrokenArchive -> UpdateFailure.Checksum
                        ApkInstaller.CheckFailure.WrongPackage,
                        ApkInstaller.CheckFailure.VersionMismatch,
                        ApkInstaller.CheckFailure.AlreadyInstalled -> UpdateFailure.Version
                    }
                )
                return@launch
            }
            is ApkInstaller.ApkCheck.Ok -> Unit
        }
        if (!ApkInstaller.canInstall(getApplication())) {
            ApkInstaller.openInstallPermission(getApplication())
            _update.value = UpdateState.Failed(
                "还差一步：在刚打开的页面里允许「安装未知应用」，回来点「重试」即可，安装包已下载好。",
                info,
                UpdateFailure.InstallPermission
            )
            return@launch
        }
        if (!ApkInstaller.install(getApplication(), file)) {
            _update.value = UpdateState.Failed(
                "系统里没有可用的安装程序，请到 Releases 页手动下载",
                info,
                UpdateFailure.Version
            )
            return@launch
        }
        // 安装页已推到前台，关掉弹窗；用户返回时若没装成，可在设置页再点一次（会复用已下载的包）
        _update.value = UpdateState.Idle
    }

    /**
     * 取消正在进行的下载。
     *
     * 只断开连接并清掉半截的 .part 文件，**不删**已经下好的完整包——
     * 用户随时可以再点一次「下载并安装」，校验通过就直接复用。
     */
    fun cancelDownload() {
        val info = (_update.value as? UpdateState.Available)?.info ?: return
        downloadCall?.cancel()
        downloadCall = null
        downloadJob?.cancel()
        downloadJob = null
        // 状态回到「有新版本、可以下载」，按钮变回「下载并安装」
        _update.value = UpdateState.Available(info)
        notify("已取消下载")
    }

    /** 失败后原地重试：复用同一份 Release 信息，已下好的包会先校验再决定是否重下 */
    fun retryUpdate() {
        val info = (_update.value as? UpdateState.Failed)?.info ?: return
        downloadUpdate(info)
    }

    fun setDouyinCookie(c: String) = viewModelScope.launch {
        val saved = Graph.settings.setDouyinCookie(c)
        _toast.value = DouyinCookieCapture.saveMessage(inputBlank = c.isBlank(), saved = saved)
    }

    /**
     * 开播提醒响铃。Android 8+ 由渠道决定，改完必须重建渠道才生效。
     *
     * 但**重建不一定成功**：用户在系统设置里手动锁定过该渠道的声音/震动后，
     * 系统会拒绝 App 的修改（实测 MIUI 上删掉重建后 mSound 仍是 null，
     * mUserLockedFields 原样保留）。这时不能假装成功——回读一次，
     * 以系统实际值落库，并明确告诉用户只能去系统设置改。
     */
    fun setNotifySound(v: Boolean) = viewModelScope.launch {
        val cur = Graph.settings.current()
        NotificationHelper.applyAlertSettings(getApplication(), v, cur.notifyVibrate)
        val actual = NotificationHelper.readLiveChannelAlert(getApplication())
        if (actual == null) {
            Graph.settings.setNotifySound(v)
            _alertRev.update { it + 1 }
            return@launch
        }
        Graph.settings.setNotifySound(actual.sound)
        Graph.settings.setNotifyVibrate(actual.vibrate)
        _alertRev.update { it + 1 }
        if (actual.sound != v) {
            _toast.value = "系统已锁定「开播提醒」的铃声，App 改不动；请在系统通知设置里调整"
        }
    }

    fun setNotifyVibrate(v: Boolean) = viewModelScope.launch {
        val cur = Graph.settings.current()
        NotificationHelper.applyAlertSettings(getApplication(), cur.notifySound, v)
        val actual = NotificationHelper.readLiveChannelAlert(getApplication())
        if (actual == null) {
            Graph.settings.setNotifyVibrate(v)
            _alertRev.update { it + 1 }
            return@launch
        }
        Graph.settings.setNotifySound(actual.sound)
        Graph.settings.setNotifyVibrate(actual.vibrate)
        _alertRev.update { it + 1 }
        if (actual.vibrate != v) {
            _toast.value = "系统已锁定「开播提醒」的震动，App 改不动；请在系统通知设置里调整"
        }
    }

    /**
     * 与系统渠道对账：声音/震动归系统管，用户可能在系统设置里改过。
     * 只把系统的实际状态写回开关，**不重建渠道**（重建会清掉他自选的铃声）。
     * 进设置页和冷启动各跑一次，开关显示的就永远是系统的真实状态。
     */
    fun syncNotifyAlertFromSystem() = viewModelScope.launch {
        val actual = NotificationHelper.readLiveChannelAlert(getApplication()) ?: return@launch
        val s = Graph.settings.current()
        if (actual.sound != s.notifySound) Graph.settings.setNotifySound(actual.sound)
        if (actual.vibrate != s.notifyVibrate) Graph.settings.setNotifyVibrate(actual.vibrate)
    }

    /** 隐藏常驻通知：服务仍在跑，只是通知降到最低可见度 */
    fun setHideMonitorNotification(v: Boolean) = viewModelScope.launch {
        Graph.settings.setHideMonitorNotification(v)
        MonitorService.refreshIfRunning(getApplication())
    }

    fun setAutoUpdateCheck(v: Boolean) = viewModelScope.launch {
        Graph.settings.setAutoUpdateCheck(v)
    }
}
