package com.example.livenotify.monitor

/**
 * 单次开播状态变化的结果。
 *
 * 独立成纯函数，避免 Android/Room 依赖，方便把「换场次、连续确认、同场去重」
 * 这些最容易回归的边界锁进单元测试。
 */
internal data class LiveTransition(
    val streak: Int,
    val confirmedLive: Boolean,
    val notificationCandidate: Boolean
)

/**
 * 判定一次开播状态变化。
 *
 * 两条路径的严格程度不同：**换场次**（sessionChanged）比「从未在播 → 在播」不可靠得多，
 * 所以换场要多确认一轮才给通知候选；首次开播保持 [confirmTimes] 原阈值，不拖慢最该及时的那条提醒。
 * 刻意不新增参数：需求只是「换场至少两轮」，由 [confirmTimes] 直接推出即可，
 * 加减参数会牵动 [MonitorEngine] 调用点与全部测试。
 */
internal fun evaluateLiveTransition(
    wasLive: Boolean,
    previousStreak: Int,
    previousSessionKey: Long,
    sessionKey: Long,
    lastNotifiedLiveStart: Long,
    nowLive: Boolean,
    confirmTimes: Int
): LiveTransition {
    if (!nowLive) return LiveTransition(streak = 0, confirmedLive = false, notificationCandidate = false)

    val hasSessionKey = sessionKey > 0L
    val sessionChanged = hasSessionKey &&
        previousSessionKey > 0L &&
        sessionKey != previousSessionKey

    // 未确认前 isLive 仍是 false；如果场次 key 没变，下一轮应继续累计，而不是从 1 重来。
    val continuesUnconfirmedObservation = !wasLive &&
        previousStreak > 0 &&
        (!hasSessionKey || previousSessionKey == sessionKey)

    val continuesCurrentSession = !sessionChanged &&
        (wasLive || continuesUnconfirmedObservation)

    val streak = if (continuesCurrentSession) {
        if (previousStreak == Int.MAX_VALUE) Int.MAX_VALUE else previousStreak + 1
    } else {
        1
    }
    val threshold = confirmTimes.coerceAtLeast(1)
    // 换场路径的阈值至少为 2：平台给的开播时刻会抖动——抖音下播后 createTime 会回退到
    // 更早一场、斗鱼未开播时仍返回上一场的 start_time、B 站断流重连后 live_time 刷新。
    // 一次抖动被当成换场就会把同一场直播重响一遍；多等一轮的代价只是换场提醒晚一个周期，
    // 这笔交换明显划算。
    val sessionThreshold = if (sessionChanged) maxOf(threshold, 2) else threshold
    val alreadyNotified = hasSessionKey && lastNotifiedLiveStart == sessionKey
    val confirmedLive = if (sessionChanged && !alreadyNotified) {
        // 换场也按更严的阈值确认：confirmedLive 会写回 isLive，若首轮就置 true，
        // 下一轮 wasLive 已经是 true、sessionChanged 也不再成立，那条「补确认」的提醒
        // 就永远发不出来（引擎只在 !wasLive 或换场时给候选）。
        // 例外：换到「上次已推送过的场次」（抖动退回去）时保持确认态——否则引擎会先撤掉
        // 这条通知，又因为 alreadyNotified 不再补发，最后直播中反而没有通知。
        streak >= sessionThreshold
    } else {
        // 「从未在播 → 在播」保持原阈值：这是用户最在意的一条提醒，不能被拖慢。
        wasLive || streak >= sessionThreshold
    }
    val notificationCandidate = (sessionChanged || !wasLive) &&
        streak >= sessionThreshold &&
        !alreadyNotified

    return LiveTransition(
        streak = streak,
        confirmedLive = confirmedLive,
        notificationCandidate = notificationCandidate
    )
}
