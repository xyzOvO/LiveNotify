package com.example.livenotify.monitor

/**
 * 开播通知 / 测试通知的 id 与场次种子规则。
 *
 * Android 的 NotificationManager.notify(id, ...) 对同一个 id 是「更新已有通知」，
 * 不保证再次响铃/震动。开播提醒必须每场都是新通知，所以 id 由「主播 + 本场场次」
 * 共同决定：同一场重试复用 id，避免重复弹；不同场次换 id，保证必然 alert。
 *
 * 纯 Kotlin，无 Android 依赖，便于 JVM 单测。
 */
object NotificationPolicy {

    /** 常驻通知固定占用 id=1，这里所有通知 id 都必须避开。 */
    const val MONITOR_ID = 1

    /** 通知 id 取低 31 位，保证恒为正数（Android 允许负数，但没必要自找麻烦）。 */
    private const val POSITIVE_INT_MASK = 0x7FFFFFFFL

    /**
     * 标题通知相对开播通知的 id 域偏移，取质数 7919。
     *
     * 为什么必须是质数且足够大：id 由 `streamerId * 31 + sessionSeed` 线性混合而来，
     * 若偏移是 31 的倍数（或与混合系数有公因子），不同主播的「开播 / 换标题」两条通知
     * 会在取模后成对位移，反而更容易撞同一 id——那会让标题变更把开播通知覆盖掉
     * （只改文字不响铃，正是 issue #3 的翻版）。7919 与 31 互质，把一个主播的两条
     * 通知稳定分到两个互不重叠的 id 区间。
     */
    private const val TITLE_ID_OFFSET = 7919L

    /**
     * 标题变更通知 id。
     *
     * 语义：**同一主播同一场次只有一条标题通知**。第一次变更用新 id 发出来（响铃），
     * 同一场次再变时 id 不变，系统按「更新已有通知」处理，通知栏里始终只有一条，
     * 不会堆成一列同名条目；再次响铃的节奏由引擎层的冷却（lastNotifiedAt）控制。
     *
     * 与 [liveNotificationId] 同参数时必然不同 id：否则开播提醒会被「换标题」
     * 当成同一条更新掉，用户听到的只有一次提示。
     */
    fun titleNotificationId(streamerId: Long, sessionSeed: Long): Int {
        val mixed = streamerId * 31L + sessionSeed + TITLE_ID_OFFSET
        val positive = (mixed and POSITIVE_INT_MASK).toInt()
        if (positive != MONITOR_ID) return positive
        // 撞上常驻通知会被它覆盖（或被它覆盖），再挪一个偏移量；
        // 挪完仍是 1 的概率可以忽略，但仍兜一次底，保证返回值恒定不等于 MONITOR_ID。
        val shifted = ((mixed + TITLE_ID_OFFSET) and POSITIVE_INT_MASK).toInt()
        return if (shifted == MONITOR_ID) MONITOR_ID + 1 else shifted
    }

    /**
     * 开播通知 id。
     *
     * sessionSeed 是当前直播场次的稳定标识：优先用平台给的开播时刻，
     * 平台没给时由 [notifySeed] 兜底成本场的某个固定时刻。
     * 用正数 int，和 streamerId 混合后避开常驻 id，避免两条通知互相覆盖。
     */
    fun liveNotificationId(streamerId: Long, sessionSeed: Long): Int {
        val mixed = streamerId * 31L + sessionSeed
        val positive = (mixed and POSITIVE_INT_MASK).toInt()
        return if (positive == MONITOR_ID) MONITOR_ID + 1 else positive
    }

    /** 测试通知 id：用当前时间种子，每次点「发送测试通知」都是新 id，保证听得到。 */
    fun testNotificationId(seed: Long): Int {
        val positive = (seed and POSITIVE_INT_MASK).toInt()
        return if (positive == MONITOR_ID) MONITOR_ID + 1 else positive
    }

    /**
     * 场次种子：给 [liveNotificationId] 用的稳定值。
     *
     * - 平台给了开播时刻 → 直接用它，跨进程重启也一致；
     * - 平台没给（`liveStartAt <= 0`）→ 新场次用「本轮时刻」，补发重试沿用「首次失败时刻」，
     *   这样同一场重试仍是同一条通知，下一场必然换 id。**不能退化成 0**，
     *   否则同一主播第二场又会命中旧 id，只改文字不响铃（issue #3 的原始现象）。
     */
    fun notifySeed(sessionKey: Long, retrySince: Long, now: Long): Long = when {
        sessionKey > 0L -> sessionKey
        retrySince > 0L -> retrySince
        else -> now
    }

    /**
     * 确认下播后是否要主动撤掉开播通知。
     *
     * 只有「上一状态在播 + 本轮确认不在播 + 确实发过通知」三件同时成立才撤：
     * - 单次失败 / Unknown 时 confirmedLive 仍为 true，不会误撤正在播的通知；
     * - 从没发过通知（种子为 0）时没有可撤的条目。
     *
     * 纯函数，便于 JVM 单测锁边界。
     */
    fun shouldCancelLiveNotification(
        wasLive: Boolean,
        confirmedLive: Boolean,
        lastNotifiedSeed: Long
    ): Boolean = wasLive && !confirmedLive && lastNotifiedSeed > 0L

    /**
     * Missing（主播/房间明确不存在）时是否要收口上一场直播。
     *
     * 只有「上一状态在播 + 平台明确确认不存在」才收：
     * - 上一状态没在播，没有进行中的会话要收，也不该改写下播时刻；
     * - 平台未确认（例如抖音纯 HTTP 404 这类可能临时误判的信号）时不收，
     *   避免把还在播的主播错误收口、误撤通知。
     *
     * 与 [shouldCancelLiveNotification] 配套：收口时再按后者判定是否撤通知。
     * 纯函数，便于 JVM 单测（数据全部虚构）。
     */
    fun shouldCloseOnMissing(
        beforeIsLive: Boolean,
        platformMissingConfirmed: Boolean
    ): Boolean = beforeIsLive && platformMissingConfirmed
}
