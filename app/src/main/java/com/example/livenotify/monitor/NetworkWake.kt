package com.example.livenotify.monitor

/**
 * 网络恢复唤醒的节流判定（纯函数，便于 JVM 单测）。
 *
 * 服务层的轮询循环用不可打断的 delay 等待下个周期：飞行模式切回、Wi-Fi 重连后
 * 要等满一个周期（真机 10 分钟，省电档更久）才会重新检测。网络恢复时提前唤醒
 * 能显著缩短这段「无网→有网」的盲区，但网络切换/抖动会在几秒内连续触发多次
 * onAvailable，若不节流就会疯狂打接口。两个门槛：
 *
 * - [MIN_SINCE_LAST_RUN_MS]：距上一次任意检测太近就不唤醒——刚跑完没意义；
 * - [WAKE_COOLDOWN_MS]：两次「网络唤醒」之间至少间隔这么久——挡住连续抖动。
 *
 * [shouldWake] 在时间回拨时按「允许唤醒」处理（差值变负即视为「很久没跑过」）：
 * 提前一轮检测的代价很小。推送冷却的口径相反——宁可少提醒一次，见
 * [PollSchedule.cooldownPassed]。
 */
object NetworkWake {
    /** 两次网络唤醒检测之间至少 60 秒 */
    const val WAKE_COOLDOWN_MS = 60_000L

    /**
     * 唤醒相对上一轮尝试最多「领先」这么久。
     * 正常情况一次唤醒只比上一轮尝试晚一个周期出头；差值远超 60 秒说明系统时间被前拨过
     * （lastWakeAt 用了新时钟、lastAttemptAt 还是旧时钟），不能当成「有未消费的唤醒」。
     */
    const val MAX_WAKE_LEAD_MS = 60_000L

    /** 距上一次任意检测至少 15 秒；刚跑完就因网络抖动重跑没有意义 */
    const val MIN_SINCE_LAST_RUN_MS = 15_000L

    fun shouldWake(lastRunAt: Long, lastWakeAt: Long, now: Long): Boolean {
        if (lastRunAt > 0L) {
            val sinceRun = now - lastRunAt
            if (sinceRun in 0L until MIN_SINCE_LAST_RUN_MS) return false
        }
        if (lastWakeAt > 0L) {
            val sinceWake = now - lastWakeAt
            if (sinceWake in 0L until WAKE_COOLDOWN_MS) return false
        }
        return true
    }

    /**
     * 轮询循环要不要跳过本轮等待、立刻重跑。
     *
     * 网络恢复信号 [lastWakeAt] 晚于「上一轮实际发起尝试的时刻」[lastAttemptAt]，
     * 说明这次唤醒还没有被任何一轮尝试消费掉，必须补跑一次，否则会白白多等一个周期。
     *
     * 关键：这里比的是 lastAttemptAt 而不是 lastRunAt。skip 分支（仅 Wi-Fi / 无网络）
     * 也算一次尝试；若只更新 lastRunAt，网络一直不满足条件时 lastWakeAt 会恒大于
     * lastRunAt，循环每轮都判定「有未消费唤醒」，退化成没有 delay 的快循环，
     * 每轮刷新 DB / 通知 / 小组件。
     *
     * lastWakeAt <= 0 表示从未唤醒，不跳过。
     *
     * 还有一个上界：只有 lastWakeAt 领先 lastAttemptAt 不超过 [MAX_WAKE_LEAD_MS] 才算
     * 有效唤醒信号。差值大得离谱说明系统时间被前拨过（lastWakeAt 是新时钟、lastAttemptAt
     * 还是旧时钟），若照「未消费」立刻重跑，就会变成没有 delay 的快循环，每轮刷新
     * DB / 通知 / 小组件。时间被回拨是相反方向：差值为负，同样落到 false，交给正常
     * delay 兜底，不会把用户永久卡在「立刻重跑」里。
     *
     * 纯函数，便于 JVM 单测。
     */
    fun shouldSkipWait(lastWakeAt: Long, lastAttemptAt: Long): Boolean {
        if (lastWakeAt <= 0L) return false
        val lead = lastWakeAt - lastAttemptAt
        return lead in 1L..MAX_WAKE_LEAD_MS
    }
}
