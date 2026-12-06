package com.example.livenotify.bili

/**
 * B 站数据接口的线路定义。纯 Kotlin、不依赖 Android，方便把线路规则锁进单元测试。
 *
 * 原来这里列的是 danmakus 第三方社区站的三条域（ukamnads.icu / api.ukamnads.icu /
 * api.danmakus.com），该站已永久关站（实测分别返 410 / 521 / 530）。现在改用
 * B 站官方公开接口：数据（当前粉丝数、房间关注数、上舰数）都从下面两个域取，
 * 粉丝历史则由本机按天积累，见 [com.example.livenotify.bili.StatsHistory]。
 */
internal object StatsEndpoint {

    /** 主站开放接口：粉丝数（relation/stat）等 */
    const val API = "https://api.bilibili.com"

    /** 直播开放接口：房间信息、主播资料、上舰数 */
    const val LIVE_API = "https://api.live.bilibili.com"

    /** 两条线路都是官方域，互为补充（主站 / 直播），不再有「主备节点」之分 */
    val ORIGINS: List<String> = listOf(API, LIVE_API)

    /**
     * 返回线路顺序。`preferred` 只为兼容旧调用方（以前用来把上次成功的域排到最前），
     * 官方接口没有可换的备用节点，一律按内置顺序返回。
     */
    fun ordered(preferred: String? = null): List<String> = ORIGINS

    /** 简单拼接：`path` 以 `/` 开头，直接接在域名后面 */
    fun rewrite(origin: String, path: String): String = origin + path

    /** 页脚展示的数据来源标签；官方接口只有一种来源，不看具体域 */
    fun label(origin: String?): String = "B站官方接口"

    /** 接口字段说明文档（社区维护的 B 站 API 收集仓库） */
    fun docsUrl(): String = "https://github.com/SocialSisterYi/bilibili-API-collect"
}
