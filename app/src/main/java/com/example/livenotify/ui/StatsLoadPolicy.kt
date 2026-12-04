package com.example.livenotify.ui

/**
 * 是否应跳过一次重复的 load(uid)。纯函数，便于 JVM 单测（无 android.jar）。
 *
 * - force=true：用户主动刷新，永不跳过；
 * - uid 不同：换人，必须加载；
 * - 同一 uid 正在加载中：跳过——这是重复请求（对话框 + LaunchedEffect 双调用）的防线；
 * - 同一 uid 已有数据且不在加载：跳过（缓存/已加载，回到老逻辑）。
 */
internal fun shouldSkipLoad(
    force: Boolean,
    curUid: Long,
    curLoading: Boolean,
    curHasData: Boolean,
    uid: Long
): Boolean {
    if (force) return false
    if (curUid != uid) return false
    return curLoading || curHasData
}
