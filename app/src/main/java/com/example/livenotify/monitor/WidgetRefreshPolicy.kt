package com.example.livenotify.monitor

/**
 * 小组件刷新判定的纯函数层（无 Android 依赖，JVM 可测）。
 *
 * 背景：WidgetUpdater 的 lastData/lastDark 是进程级单例。删光组件后进程没退，
 * 再添加时数据没变会命中旧快照提前 return，新组件停在布局的静态 initialLayout。
 * 这里把「新增 id 判定」和「是否要重建 RemoteViews」抽出来，便于单测覆盖这个回归点。
 */
internal object WidgetRefreshPolicy {
    /** 当前组件 id 里有没有上一次没渲染过的新 id（一键添加/桌面长按/onUpdate 都会走到） */
    fun hasNewWidgetId(currentIds: Set<Int>, previousIds: Set<Int>): Boolean =
        currentIds.any { it !in previousIds }

    /**
     * 是否要重建 RemoteViews。
     * force、新增 id、明暗变化、数据变化任一成立都要画一次。
     */
    fun shouldRender(
        force: Boolean,
        hasNewId: Boolean,
        darkChanged: Boolean,
        dataChanged: Boolean,
    ): Boolean = force || hasNewId || darkChanged || dataChanged
}
