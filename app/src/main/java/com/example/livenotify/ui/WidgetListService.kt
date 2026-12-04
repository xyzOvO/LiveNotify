package com.example.livenotify.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.example.livenotify.Graph
import com.example.livenotify.R
import com.example.livenotify.monitor.LiveStreamItem
import com.example.livenotify.monitor.WidgetPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * 可滚动小组件的数据源。RemoteViews 集合只能用 RemoteViewsService + Factory 驱动，
 * 条目点击只能「template + fillIn」——不能直接给子项 setOnClickPendingIntent。
 *
 * Factory 跑在主进程（RemoteViewsService 是普通 app service），所以能直读 Graph.db；
 * onDataSetChanged 允许同步读库，但头像只同步查内存缓存，未命中的交给后台并发预取，
 * 下载完成后 notifyAppWidgetViewDataChanged 触发一次重绘——绝不阻塞 launcher 回调线程。
 */
class WidgetListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsService.RemoteViewsFactory =
        WidgetListFactory(applicationContext)
}

internal class WidgetListFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    companion object {
        /** 头像预取并发上限：避免同时打满连接池，也控制内存峰值 */
        private const val AVATAR_CONCURRENCY = 4
    }

    private var items: List<LiveStreamItem> = emptyList()
    private var total: Int = 0
    private var dark: Boolean = false
    private val avatarCache = java.util.concurrent.ConcurrentHashMap<Long, android.graphics.Bitmap>()
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefetchGate = Semaphore(AVATAR_CONCURRENCY)
    private var prefetchJob: Job? = null
    private var destroyed = false

    override fun onCreate() { /* 数据源在 onDataSetChanged 里建，onCreate 别做重活（20s ANR） */ }

    override fun onDataSetChanged() {
        // 冷启动时服务可能早于 Application.onCreate，自举一次
        if (!Graph.isReady()) Graph.init(context)
        ThemePrefs.init(context)
        val systemDark = context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        dark = WidgetPalette.isDark(ThemePrefs.mode.value.name, systemDark)

        val all = runBlocking { Graph.db.streamerDao().listEnabled() }
        val enabled = all.filter { it.enabled }
        total = enabled.size
        items = enabled.filter { it.isLive && !it.missing }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.nickname })
            .map {
                LiveStreamItem(
                    id = it.id, platformId = it.platformId, nickname = it.nickname,
                    title = it.title, avatarUrl = it.avatarUrl, roomUrl = it.roomUrl,
                )
            }
        // 同步阶段只查内存缓存命中项；未命中的不在这里下载，避免 N×20s 阻塞 launcher。
        // getViewAt 已有「头像→平台图标→昵称首字」占位兜底，先显示占位即可。
        avatarCache.clear()
        items.forEach { item ->
            WidgetAvatar.peek(item.avatarUrl, dark)?.let { avatarCache[item.id] = it }
        }
        // 未命中先记录占位，后台下载完成后会被替换为新快照并触发重绘
        prefetchAvatars(items, dark)
    }

    /** 后台并发预取未命中头像，任一成功下载后通知组件重绘一次 */
    private fun prefetchAvatars(liveItems: List<LiveStreamItem>, darkMode: Boolean) {
        prefetchJob?.cancel()
        if (liveItems.isEmpty()) return
        val snapshot = liveItems.toList()
        prefetchJob = prefetchScope.launch {
            val tasks: List<Deferred<Boolean>> = snapshot.map { item ->
                async {
                    prefetchGate.withPermit {
                        if (WidgetAvatar.peek(item.avatarUrl, darkMode) != null) return@withPermit false
                        WidgetAvatar.get(item.avatarUrl, darkMode) != null
                    }
                }
            }
            val anyDownloaded = tasks.awaitAll().any { it }
            if (anyDownloaded && !destroyed) {
                // 有头像刚落缓存，刷新本地快照，让后续 getViewAt 直接命中
                snapshot.forEach { item ->
                    WidgetAvatar.peek(item.avatarUrl, darkMode)?.let { avatarCache[item.id] = it }
                }
                val awm = AppWidgetManager.getInstance(context)
                val ids = awm.getAppWidgetIds(
                    ComponentName(context, LiveWidgetProvider::class.java)
                )
                if (ids.isNotEmpty()) awm.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        prefetchJob?.cancel()
        prefetchScope.cancel()
        items = emptyList()
        avatarCache.clear()
    }

    override fun getCount(): Int = items.size

    override fun getViewAt(position: Int): RemoteViews? {
        if (position !in items.indices) return null
        val item = items[position]
        val c = WidgetPalette.colors(dark)
        val views = RemoteViews(context.packageName, R.layout.widget_list_item)
        views.setTextViewText(R.id.list_item_name, item.nickname)
        views.setTextColor(R.id.list_item_name, color(c.name))
        views.setTextViewText(R.id.list_item_title, item.title.ifBlank { "正在直播" })
        views.setTextColor(R.id.list_item_title, color(c.title))
        views.setTextColor(R.id.list_item_arrow, color(c.arrow))
        platformIconRes(item.platformId)?.let {
            views.setImageViewResource(R.id.list_item_platform, it)
        }
        views.setInt(R.id.list_item_avatar, "setBackgroundResource",
            if (dark) R.drawable.widget_avatar_bg else R.drawable.widget_avatar_bg_light)
        when {
            avatarCache[item.id] != null -> views.setImageViewBitmap(R.id.list_item_avatar, avatarCache[item.id])
            platformIconRes(item.platformId) != null ->
                views.setImageViewResource(R.id.list_item_avatar, platformIconRes(item.platformId)!!)
            else -> views.setImageViewBitmap(R.id.list_item_avatar, WidgetAvatar.initial(item.nickname, dark))
        }
        views.setInt(R.id.list_item_live_dot, "setBackgroundResource",
            if (dark) R.drawable.widget_live_dot else R.drawable.widget_live_dot_light)

        // 集合子项只能 fillIn：template 在 WidgetUpdater 里设，这里塞进本条的房间链接
        views.setOnClickFillInIntent(
            R.id.list_item_root,
            Intent().setData(Uri.parse(item.roomUrl)),
        )
        return views
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = items.getOrNull(position)?.id ?: position.toLong()
    override fun hasStableIds(): Boolean = true

    private fun color(hex: String): Int = android.graphics.Color.parseColor(hex)
}
