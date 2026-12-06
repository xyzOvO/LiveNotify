package com.example.livenotify.monitor

import android.content.Context
import android.util.Log
import com.example.livenotify.data.AppDatabase
import com.example.livenotify.data.LiveSessionEntity
import com.example.livenotify.data.Settings
import com.example.livenotify.data.SettingsRepository
import com.example.livenotify.data.StreamerEntity
import com.example.livenotify.platform.LiveState
import com.example.livenotify.platform.Outcome
import com.example.livenotify.platform.PlatformRegistry
import com.example.livenotify.platform.pickStoredNickname
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Calendar

/**
 * 检测引擎：一次轮询 = 按平台分组 → 批量拉取 → 状态对比 → 去重 → 推送 → 落库。
 *
 * 防误报 / 防重复推送的三道闸：
 *   1. 状态跳变：上次未开播，或同一主播换了一个场次 key，才可能推送；
 *   2. 连续确认：连续 [Settings.confirmTimes] 次检测到开播（抖动过滤）；
 *   3. 场次去重 + 冷却：同一场次（liveStartAt 相同）只推一次，且受冷却时间约束。
 * 网络异常或解析失败时**不改动已知状态**，只累计错误，避免把「没查到」当成「没开播」。
 */
class MonitorEngine(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository
) {
    data class Report(
        val checked: Int = 0,
        val notified: Int = 0,
        val errors: Int = 0,
        /** 本轮结束后仍未送达、还在有效期内的开播提醒数（通知被关时用来解释「为什么没收到」） */
        val pending: Int = 0,
        /**
         * 本轮应该检测的主播数。
         * 跳过时 [checked] 恒为 0，只用 checked 会把「有 20 位主播但当前不是 Wi-Fi」
         * 说成「暂无关注」，所以单独给出这个值。
         */
        val total: Int = 0,
        /** 非空表示本轮什么都没查：没有网络，或「仅 Wi-Fi」下当前不是 Wi-Fi */
        val skip: SkipReason? = null,
        val startedAt: Long = 0L,
        val finishedAt: Long = 0L
    ) {
        val durationMs: Long get() = (finishedAt - startedAt).coerceAtLeast(0L)
    }

    enum class SkipReason {
        /** 「仅 Wi-Fi 下检测」开着，当前不是 Wi-Fi */
        WIFI_ONLY,

        /** 没有可用网络（未连接，或连上了但没有出口） */
        NO_NETWORK
    }

    @Volatile
    var lastRunAt: Long = 0L
        private set

    /**
     * 上一轮「实际发起尝试」的时刻（本轮开始时刻），每次 runOnce 出口都会推进。
     *
     * 和 [lastRunAt] 的区别：lastRunAt 只在真正做了检测时更新，供 UI 显示「最近检测时间」；
     * 本字段连 skip（仅 Wi-Fi / 无网络）和空列表也算一次尝试，供轮询循环判断网络唤醒
     * 是否已被消费。若 skip 不推进它，lastWakeAt > lastAttemptAt 会恒真，
     * 循环退化成没有 delay 的快循环。
     *
     * 用「本轮开始时刻」而不是结束时刻：网络恢复发生在检测途中时，这次唤醒还没被
     * 本轮用上，结束后仍应立刻补跑一次，不能被结束时刻覆盖掉。
     */
    @Volatile
    var lastAttemptAt: Long = 0L
        private set

    /**
     * 上一轮被跳过的原因；界面据此说「等待网络」而不是「最近检测」。
     * 用 StateFlow 而不是普通字段：后台轮询在服务里跑，主页要能跟着改口。
     */
    private val _lastSkip = MutableStateFlow<SkipReason?>(null)
    val lastSkip: StateFlow<SkipReason?> = _lastSkip

    /** 上一轮实际耗时（含全部网络请求），用来解释「设置 2 分钟为什么两轮隔了 3 分钟」 */
    @Volatile
    var lastDurationMs: Long = 0L
        private set

    /** 上次清理过期历史会话的时刻（本地单调时钟之外用 wall clock 即可，6h 粒度足够） */
    @Volatile
    private var lastHistoryCleanupAt: Long = 0L

    /** 后台轮询和手动刷新共用同一状态机，必须串行执行，避免重复通知和旧快照覆盖新结果。 */
    private val runMutex = Mutex()

    /**
     * 供 UI 侧「改写主播行」的操作（暂停/恢复、移动分组等）与后台检测串行。
     *
     * runOnce 开头读 listEnabled() 拿快照、结尾 dao.updateAll() 整行写回。若用户操作夹在
     * 「读快照」和「写回」之间，enabled / group 会被旧快照整行覆盖——表现为暂停失效、
     * 分组丢失。共用这把锁后，用户操作要么整轮之前、要么整轮之后落地，不会被冲掉。
     */
    suspend fun <T> withMonitorLock(block: suspend () -> T): T = runMutex.withLock { block() }

    suspend fun runOnce(): Report = runMutex.withLock {
        val now = System.currentTimeMillis()
        val cfg = settings.current()
        // 抖音降级路径需要用户自备 Cookie（可选）
        com.example.livenotify.platform.DouyinPlatform.cookie = cfg.douyinCookie

        val dao = db.streamerDao()
        // 任何出口（skip / 空列表 / 正常完成）都算一次尝试，推进它供网络唤醒判定消费。
        // lastRunAt 保持只在真实检测时更新，UI 语义不变。
        lastAttemptAt = now
        // 主动清理过期待补发：监控关很久、主播被停用/删除时，那条待办不会再经过
        // 每轮的 PendingNotify.check() 懒判定，会一直挂在库里让诊断页显示旧值。
        val swept = dao.clearExpiredPending(now - PendingNotify.MAX_AGE_MS, now)
        if (swept > 0) Log.i(TAG, "cleared $swept expired pending notifications")

        // 历史会话清理也挂到轮询上：长期不重启 App 时仍按 6h 节流清理 90 天前的记录。
        if (HistoryCleanup.due(lastHistoryCleanupAt, now)) {
            lastHistoryCleanupAt = now
            try {
                val removed = db.liveSessionDao().deleteOlderThan(now - HistoryCleanup.RETENTION_MS)
                if (removed > 0) Log.i(TAG, "cleared $removed old live sessions")
            } catch (t: Throwable) {
                // 清理失败不能拖垮本轮检测，下一轮 6h 后再试
                Log.w(TAG, "history cleanup failed", t)
            }
        }

        val all = dao.listEnabled()
        if (all.isEmpty()) {
            lastRunAt = now
            return Report(startedAt = now, finishedAt = now)
        }

        // 没网 / 网络连上了但没有出口：整轮跳过。一次请求都不发，
        // 既不累加主播的错误次数，也不改开播状态——「查不到」不等于「没开播」。
        val net = NetworkState.read(context)
        val skip = skipReason(cfg.wifiOnly, net)
        if (skip != null) {
            _lastSkip.value = skip
            return Report(
                total = all.size,
                skip = skip,
                startedAt = now,
                finishedAt = System.currentTimeMillis()
            )
        }
        _lastSkip.value = null

        val quiet = inQuietWindow(cfg, now)
        val updates = ArrayList<StreamerEntity>(all.size)
        var notified = 0
        var errors = 0

        val baseIntervalMs = cfg.pollIntervalSec * 1000L
        for ((platformId, items) in all.groupBy { it.platformId }) {
            val platform = PlatformRegistry.get(platformId)
            if (platform == null) {
                items.forEach {
                    updates.add(it.copy(errorCount = it.errorCount + 1, lastError = "未知平台：$platformId"))
                }
                errors += items.size
                continue
            }

            // 连续失败的主播按退避间隔跳过，本轮不发请求、不改状态、不计错误
            val backoffIds = items.filter {
                FailureBackoff.shouldSkip(it.errorCount, it.lastCheckedAt, now, baseIntervalMs)
            }.map { it.id }.toHashSet()
            val fetchItems = items.filter { it.id !in backoffIds }

            val outcomes = if (fetchItems.isEmpty()) {
                emptyMap()
            } else try {
                platform.fetch(fetchItems.map { it.anchorId })
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "fetch failed on ${platform.id}", t)
                emptyList()
            }.associateBy { it.anchorId }

            for (s in items) {
                if (s.id in backoffIds) continue // 退避中：保持原样，既不推送也不累加错误
                when (val o = outcomes[s.anchorId]) {
                    null -> {
                        errors++
                        updates.add(
                            s.copy(
                                lastCheckedAt = now,
                                errorCount = s.errorCount + 1,
                                lastError = "未返回检测结果"
                            )
                        )
                    }

                    is Outcome.Missing -> {
                        // 主播注销 / 房间删除：明确标记，不再推送，保留条目等待用户处理。
                        // 平台层已把 Missing 语义收敛为「明确不存在」（抖音纯 HTTP 404 改判
                        // Failed(retryable)），这里可以安全收口；但只在上一状态在播时收，
                        // 避免误改下播时刻 / 误撤通知。
                        val shouldClose = NotificationPolicy.shouldCloseOnMissing(
                            beforeIsLive = s.isLive,
                            platformMissingConfirmed = true
                        )
                        if (shouldClose) {
                            // 复用下播收口：openSession + close，写 endAtMs=now；失败只记日志
                            try {
                                withContext(NonCancellable) {
                                    closeOpenSession(
                                        platformId = s.platformId,
                                        anchorId = s.anchorId,
                                        now = now,
                                        snapshotTitle = s.title,
                                        event = SessionEvent.CLOSE
                                    )
                                }
                            } catch (t: Throwable) {
                                Log.e(TAG, "close session on missing failed for id=${s.id}", t)
                            }
                            // 确认不再播：按统一口径撤掉上一场开播通知
                            if (NotificationPolicy.shouldCancelLiveNotification(
                                    wasLive = s.isLive,
                                    confirmedLive = false,
                                    lastNotifiedSeed = s.lastNotifiedLiveStart
                                )
                            ) {
                                NotificationHelper.cancelLiveNotification(
                                    context, s.id, s.lastNotifiedLiveStart
                                )
                            }
                        }
                        updates.add(
                            s.copy(
                                missing = true,
                                isLive = false,
                                liveStreak = 0,
                                // 收口的同时清本场开播时刻、补记下播时刻，
                                // 否则孤立会话 endAtMs=0 永远不会被历史清理删掉
                                liveStartAt = if (shouldClose) 0L else s.liveStartAt,
                                lastLiveEndAt = if (shouldClose) now else s.lastLiveEndAt,
                                pendingNotifySession = 0L,
                                pendingNotifySince = 0L,
                                lastCheckedAt = now,
                                errorCount = 0,
                                lastError = o.reason
                            )
                        )
                    }

                    is Outcome.Failed -> {
                        errors++
                        // 平台层的 retryable 分类终于接上退避：接口变更/解析失败（不可重试）
                        // 比网络抖动更快进入退避，避免明知不会自愈还每轮徒增请求。
                        val step = FailureBackoff.failureStep(o.retryable)
                        AppLogger.record(
                            dao = db.appLogDao(),
                            category = AppLogger.CAT_DETECT,
                            severity = if (o.retryable) AppLogger.SEV_WARN else AppLogger.SEV_ERROR,
                            message = o.reason,
                            anchorId = s.anchorId,
                            platformId = s.platformId
                        )
                        updates.add(
                            s.copy(
                                lastCheckedAt = now,
                                errorCount = s.errorCount + step,
                                lastError = o.reason
                            )
                        )
                    }

                    is Outcome.Ok -> {
                        val snap = o.snapshot
                        val nowLive = snap.state == LiveState.LIVE
                        val sessionKey = snap.liveStartAt
                        val transition = evaluateLiveTransition(
                            wasLive = s.isLive,
                            previousStreak = s.liveStreak,
                            previousSessionKey = s.liveStartAt,
                            sessionKey = sessionKey,
                            lastNotifiedLiveStart = s.lastNotifiedLiveStart,
                            nowLive = nowLive,
                            confirmTimes = cfg.confirmTimes
                        )
                        val cooldownOk = PollSchedule.cooldownPassed(
                            lastNotifiedAt = s.lastNotifiedAt,
                            now = now,
                            cooldownMin = cfg.cooldownMin
                        )
                        // 免打扰时段主动抑制：这场就不提醒了，也不排队补发。
                        // 否则安静时段一结束就会突然弹一条深夜开播的通知，而这正是用户
                        // 打开免打扰要避免的——和改造前的行为保持一致。
                        val suppressed = quiet && cfg.quietNoNotify
                        val pending = PendingNotify.check(
                            pendingSession = s.pendingNotifySession,
                            pendingSince = s.pendingNotifySince,
                            sessionKey = sessionKey,
                            now = now
                        )
                        val wantsFresh = transition.notificationCandidate && cooldownOk && !suppressed
                        // 上一轮没发出去（通知总开关 / 渠道被关）：这一轮接着试
                        val wantsRetry = !wantsFresh && !suppressed && cooldownOk &&
                            transition.confirmedLive && pending == PendingNotify.Verdict.RETRY

                        // 默认清空待办：下播、换场、过期、被免打扰抑制都不该再补。
                        // 需要保留时在下面回填，避免每条分支都写一遍清空逻辑。
                        var updated = s.copy(
                            nickname = pickStoredNickname(snap.nickname, s.nickname),
                            avatarUrl = snap.avatarUrl ?: s.avatarUrl,
                            title = snap.title.ifBlank { s.title },
                            // 平台附注跟着最新一次检测走；本次没给就清空，避免残留旧状态
                            note = snap.note?.takeIf { it.isNotBlank() } ?: "",
                            roomUrl = snap.roomUrl,
                            displayId = snap.displayId,
                            isLive = transition.confirmedLive,
                            liveStreak = transition.streak,
                            // 本场开播时刻只在直播中有值；未开播清零
                            liveStartAt = if (nowLive) sessionKey else 0L,
                            // 「上次开播」永久保留，且只前进不后退：斗鱼未开播时仍返回上一场
                            // start_time，抖音下播后 createTime 会退回更早一场（见 LiveStartStamp）
                            lastLiveStartAt = keepLatestLiveStart(
                                previous = s.lastLiveStartAt,
                                observed = sessionKey
                            ),
                            // 检测到 开播 → 未开播 跳变时，记下下播时刻（此刻）
                            lastLiveEndAt = if (!nowLive && s.isLive) now else s.lastLiveEndAt,
                            pendingNotifySession = 0L,
                            pendingNotifySince = 0L,
                            lastCheckedAt = now,
                            missing = false,
                            errorCount = 0,
                            lastError = null
                        )

                        // 直播标题变更提醒。
                        //
                        // 判定必须拿写库**之前**的 s.title 当旧值：上面 updated 里已经把
                        // snap.title 写进去了，用 updated.title 比较恒相等，这条提醒等于没有。
                        //
                        // 判定点在开播推送之前，所以用 willTryLiveNotify 代替还没产生的
                        // notifySent：只要本轮会尝试发开播通知就跳过标题提醒，免得「开播 + 换标题」
                        // 两条一起响。两者口径一致——同一个渠道、同一套权限，开播发不出去时
                        // 标题通知也发不出去。
                        val willTryLiveNotify = transition.confirmedLive && (wantsFresh || wantsRetry)
                        // 场次种子必须与开播通知落库的口径完全一致：平台给了开播时刻就是它；
                        // 没给（虎牙 liveStartAt=0）时沿用开播通知当时落库的兜底种子，而不是每轮
                        // 重新取 now——否则同一场每轮都算出新 id，用户会被反复提醒，撤销也撤不掉。
                        val titleSeed = NotificationPolicy.notifySeed(
                            sessionKey = sessionKey,
                            retrySince = if (sessionKey > 0L) 0L else s.lastNotifiedLiveStart,
                            now = now
                        )
                        // 同场次 = 这一场确实已经发过开播通知（lastNotifiedLiveStart 就是它）。
                        // 没发过说明用户可能还没看到这场，标题变更提醒排在开播提醒之后再说。
                        val sessionStable = s.lastNotifiedLiveStart > 0L &&
                            s.lastNotifiedLiveStart == titleSeed
                        if (!suppressed && !willTryLiveNotify && sessionStable &&
                            shouldAlertTitleChange(
                                previousTitle = s.title,
                                newTitle = snap.title,
                                wasLive = s.isLive,
                                confirmedLive = transition.confirmedLive,
                                sessionStable = sessionStable,
                                lastNotifiedAt = s.lastNotifiedAt,
                                now = now,
                                cooldownMin = cfg.cooldownMin
                            )
                        ) {
                            if (NotificationHelper.notifyTitleChange(
                                    context,
                                    updated,
                                    titleSeed,
                                    s.title,
                                    snap.title
                                )
                            ) {
                                // 复用开播提醒的冷却字段：标题变更不该另开一条时间线，
                                // 也避免为它新增 Room 列（迁移成本远大于收益）。
                                updated = updated.copy(lastNotifiedAt = now)
                            } else {
                                // 发不出去只记日志，绝不写 pendingNotify*：
                                // 那是开播提醒的补发队列，标题随时会再变，补发没有意义。
                                AppLogger.record(
                                    dao = db.appLogDao(),
                                    category = AppLogger.CAT_NOTIFY,
                                    severity = AppLogger.SEV_WARN,
                                    message = "标题变更提醒未送达",
                                    anchorId = s.anchorId,
                                    platformId = s.platformId
                                )
                            }
                        }

                        // 确认下播（wasLive=true 且 confirmedLive=false）：撤掉上一场开播通知。
                        // 单次失败/Unknown 时 confirmedLive 仍为 true，绝不会误撤正在播的通知。
                        // 用「已发过通知的场次种子」反推 id，和发通知时的 seed 口径一致。
                        if (NotificationPolicy.shouldCancelLiveNotification(
                                wasLive = s.isLive,
                                confirmedLive = transition.confirmedLive,
                                lastNotifiedSeed = s.lastNotifiedLiveStart
                            )
                        ) {
                            NotificationHelper.cancelLiveNotification(
                                context, s.id, s.lastNotifiedLiveStart
                            )
                            // 标题通知与开播通知是两个 id，撤一个不会连带另一个；
                            // 种子 <= 0（从没发过）时 cancelTitleNotification 自己会直接返回。
                            NotificationHelper.cancelTitleNotification(
                                context, s.id, s.lastNotifiedLiveStart
                            )
                        }

                        var notifySent: Boolean? = null // 本轮是否尝试过推送：null=没尝试
                        if (transition.confirmedLive && (wantsFresh || wantsRetry)) {
                            val lateByMs = if (wantsRetry) {
                                (now - s.pendingNotifySince).coerceAtLeast(0L)
                            } else {
                                0L
                            }
                            // 场次种子：平台没给开播时刻时不能退化成 0，否则同一主播第二场
                            // 会复用旧 id、只更新文字不响铃（issue #3）。重试沿用首次失败时刻。
                            val notifySeed = NotificationPolicy.notifySeed(
                                sessionKey = sessionKey,
                                retrySince = if (wantsRetry) s.pendingNotifySince else 0L,
                                now = now
                            )
                            if (NotificationHelper.notifyLive(
                                    context,
                                    updated,
                                    snap,
                                    lateByMs,
                                    notifySeed,
                                    previousSessionSeed = s.lastNotifiedLiveStart
                                )
                            ) {
                                updated = updated.copy(
                                    lastNotifiedAt = now,
                                    // 落库必须用兜底后的实际种子：虎牙 liveStartAt=0 → sessionKey=0，
                                    // 若落 0，撤销通知时反推 id 的种子恒为 0，永远撤不掉。
                                    // B站/斗鱼/抖音 sessionKey>0，notifySeed==sessionKey，行为不变。
                                    lastNotifiedLiveStart = notifySeed
                                )
                                notified++
                                notifySent = true
                            } else {
                                // 发不出去（权限或渠道被关）就把这一场记成待办。
                                // 有效期从**第一次**失败算起：反复失败只刷新记录、不续期，
                                // 否则用户一直不开权限，这条待办会永远不过期。
                                updated = updated.copy(
                                    pendingNotifySession =
                                        if (wantsRetry) s.pendingNotifySession else sessionKey,
                                    pendingNotifySince =
                                        if (wantsRetry) s.pendingNotifySince else now
                                )
                                notifySent = false
                                AppLogger.record(
                                    dao = db.appLogDao(),
                                    category = AppLogger.CAT_NOTIFY,
                                    severity = AppLogger.SEV_WARN,
                                    message = "开播提醒未送达，已记入待补发",
                                    anchorId = s.anchorId,
                                    platformId = s.platformId
                                )
                            }
                            // 通知结果必须立刻落库：晚一步进程被杀，下一轮就会重复提醒、
                            // 或者（失败时没记下来）从此漏掉这一场。
                            try {
                                withContext(NonCancellable) { dao.update(updated) }
                            } catch (t: Throwable) {
                                Log.e(TAG, "persist notify state failed for id=${s.id}", t)
                            }
                        } else if (!suppressed && transition.confirmedLive &&
                            pending == PendingNotify.Verdict.RETRY
                        ) {
                            // 冷却还没过 / 还没到确认次数：待办留着，下一轮再试
                            updated = updated.copy(
                                pendingNotifySession = s.pendingNotifySession,
                                pendingNotifySince = s.pendingNotifySince
                            )
                        }
                        // 开播历史：会话的开/收口与通知状态落库。失败只记日志，绝不影响本轮检测主流程。
                        try {
                            withContext(NonCancellable) {
                                recordSession(s, updated, sessionKey, notifySent)
                            }
                        } catch (t: Throwable) {
                            Log.e(TAG, "record session failed for id=${s.id}", t)
                        }
                        updates.add(updated)
                    }
                }
            }
        }

        if (updates.isNotEmpty()) dao.updateAll(updates)
        // 运行日志治理：每轮检测末尾按 7 天 TTL + 5000 条上限裁剪；失败不影响主流程。
        try {
            AppLogger.maintain(db.appLogDao(), now)
        } catch (t: Throwable) {
            Log.w(TAG, "app log maintain failed", t)
        }
        lastRunAt = System.currentTimeMillis()
        lastDurationMs = (lastRunAt - now).coerceAtLeast(0L)
        return Report(
            checked = all.size,
            notified = notified,
            errors = errors,
            pending = updates.count { it.pendingNotifySince > 0L },
            total = all.size,
            startedAt = now,
            finishedAt = lastRunAt
        )
    }

    /**
     * 收口某主播当前进行中的会话（openSession + close），供下播 / 换场 / Missing 复用。
     *
     * @param event CLOSE=下播或 Missing 收口；SWITCH=换场（此时快照已是下一场，标题不能回填）
     */
    private suspend fun closeOpenSession(
        platformId: String,
        anchorId: String,
        now: Long,
        snapshotTitle: String,
        event: SessionEvent
    ) {
        db.liveSessionDao().openSession(platformId, anchorId)?.let { cur ->
            // 标题必须用会话自己记录的那份：换场时 after.title 已是下一场的标题，
            // 直接写会把上一场的历史标题覆盖掉（前一场标题消失）
            db.liveSessionDao().close(
                cur.id,
                now,
                closingSessionTitle(cur.title, snapshotTitle, event)
            )
        }
    }

    /**
     * 把本轮的开播状态变化写进历史会话表。
     *
     * @param before 检测前的主播状态（旧快照）
     * @param after 本轮写回后的状态（isLive 已是本轮结论）
     * @param sessionKey 平台给的本场开播时刻（秒）
     * @param notifySent 本轮是否尝试推送（true 成功 / false 失败 / null 未尝试）
     */
    private suspend fun recordSession(
        before: StreamerEntity,
        after: StreamerEntity,
        sessionKey: Long,
        notifySent: Boolean?
    ) {
        val sdao = db.liveSessionDao()
        val now = after.lastCheckedAt
        val event = sessionEvent(before, after.isLive, sessionKey)

        // 下播 / 换场：先收口进行中的会话（复用 Missing 分支同一段逻辑）
        if (event == SessionEvent.CLOSE || event == SessionEvent.SWITCH) {
            closeOpenSession(
                platformId = before.platformId,
                anchorId = before.anchorId,
                now = now,
                snapshotTitle = after.title,
                event = event
            )
        }

        if (event == SessionEvent.OPEN || event == SessionEvent.SWITCH) {
            // 开播 / 换场：建一条新会话，带上本轮的推送结果
            sdao.insert(
                LiveSessionEntity(
                    platformId = after.platformId,
                    anchorId = after.anchorId,
                    nickname = after.nickname,
                    startAtSec = sessionKey,
                    startedAtMs = now,
                    title = after.title,
                    notified = notifySent == true,
                    notifyFailed = notifySent == false
                )
            )
        } else if (after.isLive) {
            // 直播中：持续更新标题；补发成功/失败时同步推送状态
            sdao.openSession(after.platformId, after.anchorId)?.let { cur ->
                sdao.updateTitle(cur.id, after.title)
                if (notifySent != null) {
                    sdao.setNotifyState(cur.id, notifySent == true, notifySent == false)
                }
            }
        }
    }

    /**
     * 计算下一次轮询的间隔。
     * 算法在 [PollSchedule] 里，设置页展示的「实际每 X 分钟」走的是同一段代码。
     */
    suspend fun nextDelayMs(): Long {
        val cfg = settings.current()
        return PollSchedule.plan(
            cfg = cfg,
            network = networkKind(),
            quiet = inQuietWindow(cfg, System.currentTimeMillis())
        ).effectiveMs
    }

    /**
     * 当前网络类型（设置页状态卡用）。判定细节集中在 [NetworkState]：
     * 判断不出来时返回 OTHER——「仅 Wi-Fi」会因此跳过本轮，
     * 宁可少查一次，也不要在用户以为不耗流量时偷偷联网。
     */
    fun networkKind(): NetworkKind = NetworkState.read(context).kind

    /** 当前网络能不能真的上网（已通过系统连通性验证） */
    fun netStatus(): NetStatus = NetworkState.read(context).status

    /** 当前是否处于免打扰时段（仅按小时/分钟判断，不看日期） */
    fun inQuietWindow(cfg: Settings, now: Long): Boolean {
        if (!cfg.quietEnabled) return false
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return PollSchedule.inQuietWindow(cfg.quietStartMin, cfg.quietEndMin, minuteOfDay)
    }

    companion object {
        private const val TAG = "MonitorEngine"

        /**
         * 纯函数：此刻的网络是否满足检测条件。
         * 主页状态行与 [runOnce] 共用，保证界面说的和后台做的是同一套判据、同一个优先级
         * （「仅 Wi-Fi」是用户自己的选择，优先于「没有网络」这种故障说明）。
         */
        fun skipReason(wifiOnly: Boolean, net: NetSnapshot): SkipReason? = when {
            wifiOnly && net.kind != NetworkKind.WIFI -> SkipReason.WIFI_ONLY
            !net.online -> SkipReason.NO_NETWORK
            else -> null
        }
    }
}
