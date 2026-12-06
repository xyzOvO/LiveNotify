package com.example.livenotify.monitor

/**
 * 直播标题变更的判定规则。
 *
 * 标题变更的误报面比开播提醒宽得多，实际会遇到的脏数据至少有四类：
 *   1. 没开播也在改标题——平台把「预告标题」当公告位，一改就响铃纯属骚扰；
 *   2. 平台运营用零宽字符、全角空格做「看起来没变」的排版微调；
 *   3. 开播/下播瞬间标题被清空或只剩一个字；
 *   4. 换场次时标题顺带变了——那本来就该由开播提醒负责，再响一次就是双响。
 *
 * 所以判定全部收在这一个纯函数里（无 Android 依赖），把上面四类边界逐条钉进
 * [com.example.livenotify.TitleChangeTest]，不用起模拟器也能锁住回归。
 */

/** 零宽字符：U+200B 零宽空格 / U+200C 零宽非连接 / U+200D 零宽连接 / U+FEFF BOM */
private const val ZERO_WIDTH_CHARS = "\u200B\u200C\u200D\uFEFF"

/**
 * 连续空白：除 `\s` 外还要吃掉不换行空格（U+00A0）和全角空格（U+3000）。
 * Java 正则的 `\s` 默认不含这两个，而它们恰恰是中文标题里最常见的「隐形差异」。
 */
private val BLANK_RUN = Regex("[\\s\\u00A0\\u3000]+")

/**
 * 标题归一化：去零宽字符 → 连续空白折叠成单个半角空格 → 去首尾空白。
 *
 * 只用于**比较**和展示，不写回数据库：用户看到的标题应当保持平台原样，
 * 归一化只是为了让「A　B」和「A B」不被当成两次变更。
 */
internal fun normalizeTitle(raw: String): String =
    raw.filterNot { ZERO_WIDTH_CHARS.indexOf(it) >= 0 }
        .replace(BLANK_RUN, " ")
        .trim()

/**
 * 本轮是否要提醒「直播标题变了」。
 *
 * 按顺序短路，每条都对应一类不该打扰用户的情况：
 *   1. [wasLive] && [confirmedLive]：只在「本来就在播、本轮仍确认在播」时比较。
 *      下播后平台改的预告标题不算变更；单次失败/Unknown 也不算（confirmedLive 仍为 true 除外，
 *      此时状态没变，本来就该按标题变化正常提醒）。
 *   2. [previousTitle] 非空：第一次拿到标题只能当基线。否则新关注一个主播，
 *      首轮就会因为「空 → 有」响一次。
 *   3. 归一化后必须真的不同，且新标题归一化后至少 2 个字符：挡清空、单字抖动
 *      （「播」→「中」这种平台自动改写）。
 *   4. [sessionStable]：必须还是同一场次。换场次由开播提醒负责，这里再响就是双响。
 *   5. 冷却：复用开播提醒的 [PollSchedule.cooldownPassed]，时间被往回调时按「已过」处理，
 *      与开播提醒保持同一套语义。
 *
 * 纯函数，便于 JVM 单测。
 */
internal fun shouldAlertTitleChange(
    previousTitle: String,
    newTitle: String,
    wasLive: Boolean,
    confirmedLive: Boolean,
    sessionStable: Boolean,
    lastNotifiedAt: Long,
    now: Long,
    cooldownMin: Int
): Boolean {
    if (!wasLive || !confirmedLive) return false
    if (previousTitle.isBlank()) return false

    val oldNormalized = normalizeTitle(previousTitle)
    val newNormalized = normalizeTitle(newTitle)
    if (newNormalized == oldNormalized) return false
    if (newNormalized.length < 2) return false

    if (!sessionStable) return false

    return PollSchedule.cooldownPassed(lastNotifiedAt, now, cooldownMin)
}
