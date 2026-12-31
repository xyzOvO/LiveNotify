package com.example.livenotify.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.livenotify.R
import com.example.livenotify.data.EasterEggs
import com.example.livenotify.data.StreamerEntity
import com.example.livenotify.monitor.MonitorEngine
import com.example.livenotify.monitor.NotificationHelper
import com.example.livenotify.monitor.PollSchedule
import com.example.livenotify.net.describeNetworkMessage
import com.example.livenotify.platform.PlatformRegistry
import com.example.livenotify.update.ReleaseNotes
import com.example.livenotify.update.UpdateApi
import com.example.livenotify.util.AutoStartHelper
import com.example.livenotify.util.ShareText
import com.example.livenotify.util.Format
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** 各平台官方图标（圆形徽标：iTunes 512px App 图标 / 官方 favicon 生成） */
@DrawableRes
fun platformIconRes(platformId: String): Int? = when (platformId) {
    "bilibili" -> R.drawable.ic_platform_bilibili
    "douyin" -> R.drawable.ic_platform_douyin
    "douyu" -> R.drawable.ic_platform_douyu
    "huya" -> R.drawable.ic_platform_huya
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
    vm: MainViewModel,
    onOpenSettings: () -> Unit,
    /** 通知权限授权结果的自增计数：授权是一次性回调，用它驱动重新读取权限状态 */
    permissionRevision: Int = 0,
    /** 打开 B 站数据页（传入该主播的 uid） */
    onOpenStats: (Long) -> Unit = {},
    /** 打开开播历史页 */
    onOpenHistory: () -> Unit = {},
    /** 打开分组管理页 */
    onOpenGroups: () -> Unit = {},
    /** 系统分享带进来的文案；只用于预填添加框，消费后由调用方置空 */
    sharedText: String? = null,
    onConsumeSharedText: () -> Unit = {}
) {
    val list by vm.streamers.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val lastCheck by vm.lastCheckedAt.collectAsStateWithLifecycle()
    val toast by vm.toast.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val egg by vm.egg.collectAsStateWithLifecycle()
    val updateState by vm.update.collectAsStateWithLifecycle()
    // 界面显示的是「服务真的在跑」，不是「设置里开着」
    val monitorRunning by vm.monitorRunning.collectAsStateWithLifecycle()
    // 实时网络快照：断网 / 「仅 Wi-Fi」下走流量时，主页状态行要立刻改口，
    // 不能等下一轮轮询（那中间的几分钟界面等于在撒谎）
    val net = rememberNetSnapshot()
    // 实际检测间隔与设置页、后台引擎同一算法，界面不说「每 N 秒」这种会被网络倍数打破的假话
    val effectiveIntervalSec = PollSchedule.plan(settings, net.kind, false).effectiveSec
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // 通知权限状态必须在两个时机重读：① 从系统通知设置页返回；② 运行时权限弹窗点了允许。
    // Compose 不会因 Activity onResume 自动重组，不刷新的话提示条会一直挂着。
    var canNotify by remember { mutableStateOf(NotificationHelper.canNotify(context)) }
    LaunchedEffect(permissionRevision) {
        canNotify = NotificationHelper.canNotify(context)
    }
    // 空列表引导里的权限三态要跟着「回到前台」重读，否则从系统设置放权回来还显示旧值
    var permsTick by remember { mutableStateOf(0) }
    val batteryFree = remember(permsTick) { AutoStartHelper.isIgnoringBatteryOptimizations(context) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                canNotify = NotificationHelper.canNotify(context)
                permsTick++
                // 服务被系统/ROM 回收后回到前台，顺手补一次启动
                vm.ensureMonitorRunning()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // ── 搜索与筛选：纯 UI 派生，保持 vm.streamers 是完整列表（后台检测与常驻通知都靠它）
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var platformFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var liveOnly by rememberSaveable { mutableStateOf(false) }
    /** 只看失效：主播 / 房间已不存在的卡片集中列出来，方便一次性清理 */
    var missingOnly by rememberSaveable { mutableStateOf(false) }
    /** 分组筛选：null=全部，""=未分组，其它=组名 */
    var groupFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val searchFocus = remember { FocusRequester() }
    val visible = remember(list, query, platformFilter, liveOnly, missingOnly, groupFilter) {
        list.filter { s ->
            matchesSearchQuery(query, s.nickname, s.displayId, s.anchorId, s.note) &&
                (platformFilter == null || s.platformId == platformFilter) &&
                (groupFilter == null || s.group == groupFilter) &&
                (!liveOnly || (s.enabled && s.isLive && !s.missing)) &&
                matchesMissingFilter(missingOnly, s.missing)
        }
    }
    // 失效计数：给筛选区的徽标与「只看失效」入口提供数字，不参与过滤本身
    val missingCount = remember(list) { list.count { it.missing } }
    val hasFilter = query.isNotBlank() || platformFilter != null || liveOnly || missingOnly || groupFilter != null

    // ── 分组展开/折叠。搜索时不分组，直接平铺结果，避免分组头干扰查找 ──
    val grouped = remember(visible, searchOpen) {
        if (searchOpen) null else groupVisible(visible)
    }
    var collapsedGroups by rememberSaveable { mutableStateOf(setOf<String>()) }
    val groupNames by vm.groups.collectAsStateWithLifecycle()

    // 只清筛选条件、保留搜索面板：多条件叠加时不用逐个 chip 滑回起点点「全部」
    val clearFilters: () -> Unit = {
        query = ""
        platformFilter = null
        liveOnly = false
        missingOnly = false
        groupFilter = null
    }
    // 关闭搜索 = 结束这一轮筛选：条件和面板一起清掉，避免「关了搜索但列表还是筛过的」
    val closeSearch: () -> Unit = {
        clearFilters()
        searchOpen = false
        keyboard?.hide()
    }
    // 展开后自动聚焦并弹键盘；先等一帧，确保输入框已经进入组合
    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            withFrameNanos { }
            runCatching { searchFocus.requestFocus() }
            keyboard?.show()
        }
    }
    // 搜索展开时返回键只收搜索，别直接退出 App
    BackHandler(enabled = searchOpen) { closeSearch() }

    val listState = rememberLazyListState()
    // 一滚列表就收键盘：搜索时键盘占掉半屏，翻结果时它只会挡路
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .filter { it }
            .collect { keyboard?.hide() }
    }

    var showAdd by remember { mutableStateOf(false) }
    /** 从系统分享带进来的文案，用于预填添加框；null 表示手工点开的空白框 */
    var addInitialText by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<StreamerEntity?>(null) }
    var actionFor by remember { mutableStateOf<StreamerEntity?>(null) }
    /** 恢复关注要联网取一次快照，期间锁住按钮避免重复点击 */
    var enabledBusy by remember { mutableStateOf(false) }

    // ── 分组相关弹窗 ──
    // 新建/改名/删除全部在独立的 GroupManageScreen 里做（首页「分组」按钮进去），
    // 这里只留「把某位主播移到哪个组」——那是卡片操作，不该跳页。
    /** 要把某位主播移到哪个组；null 表示没在移动 */
    var moveFor by remember { mutableStateOf<StreamerEntity?>(null) }

    // 分享文案只在这里预填，绝不自动落库：仍然由用户看到识别结果后点「添加」
    LaunchedEffect(sharedText) {
        val incoming = sharedText
        if (!incoming.isNullOrBlank()) {
            addInitialText = incoming
            showAdd = true
            onConsumeSharedText()
        }
    }

    // 相对时间自刷新，避免「已播 5 分钟」卡住不动
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(20_000)
            now = System.currentTimeMillis()
        }
    }

    LaunchedEffect(toast) {
        toast?.let {
            snackbar.showSnackbar(it)
            vm.consumeToast()
        }
    }

    // 启动时静默检查一次新版本（设置里可关）；有更新才弹窗
    LaunchedEffect(Unit) { vm.autoCheckUpdate() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        // targetSdk 35 强制 edge-to-edge，M3 的 snackbarHost 插槽不避让系统栏，
        // 不加这一层「撤销」按钮会落到手势条下面，点不到
        snackbarHost = { SnackbarHost(snackbar, modifier = Modifier.navigationBarsPadding()) },
        floatingActionButton = {
            // 搜索/筛选时用不到添加，收起来免得键盘弹出后压住结果
            if (!searchOpen) {
                ExtendedFloatingActionButton(
                    onClick = { addInitialText = null; showAdd = true },
                    // 滚离顶部就收成小圆：长文字按钮停在右下角会压住最后一张卡片
                    expanded = listState.firstVisibleItemIndex == 0,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("添加关注") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { vm.checkNow() },
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // 搜索时不显示 FAB，底部留白也收掉，别让结果区凭空空一截
                contentPadding = PaddingValues(bottom = if (searchOpen) 24.dp else 96.dp)
            ) {
                item {
                    HeroHeader(
                        total = list.count { it.enabled },
                        liveCount = list.count { it.enabled && it.isLive },
                        pausedCount = list.count { !it.enabled },
                        monitoring = settings.monitorEnabled && monitorRunning,
                        skip = MonitorEngine.skipReason(settings.wifiOnly, net),
                        refreshing = refreshing,
                        onRefresh = { vm.checkNow() },
                        onOpenHistory = onOpenHistory,
                        onOpenSettings = onOpenSettings
                    )
                }

                item {
                    MonitorBar(
                        enabled = settings.monitorEnabled,
                        intervalSec = settings.pollIntervalSec,
                        effectiveSec = effectiveIntervalSec,
                        lastCheck = lastCheck,
                        // 当前处于失败状态的主播数：让「一直在重试」这件事看得见
                        failedCount = list.count { it.enabled && it.errorCount > 0 },
                        onToggle = vm::setMonitorEnabled
                    )
                }

                if (!canNotify) {
                    item {
                        NoticeCard(
                            text = "通知权限未开启，开播提醒送不到你手机上。",
                            action = "去开启",
                            onAction = { NotificationHelper.openNotificationSettings(context) }
                        )
                    }
                }

                // 设置里开着、服务却没跑：以前这种情况界面仍显示「监控中」，属于静默失败
                if (settings.monitorEnabled && !monitorRunning) {
                    item {
                        NoticeCard(
                            text = "后台检测没有在运行，可能收不到开播提醒（部分系统会拦截后台启动）。",
                            action = "重启",
                            onAction = { vm.setMonitorEnabled(true) }
                        )
                    }
                }

                if (list.isEmpty()) {
                    item {
                        EmptyState(
                            onAdd = { addInitialText = null; showAdd = true },
                            canNotify = canNotify,
                            batteryFree = batteryFree,
                            onNotify = vm::notify
                        )
                    }
                } else {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "关注的主播",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.outline
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                if (searchOpen && hasFilter) "${visible.size} / ${list.size} 位"
                                else "${list.count { it.enabled }} 位关注中",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                            )
                            if (!searchOpen) {
                                TextButton(onClick = onOpenGroups) {
                                    Text("分组")
                                }
                                IconButton(onClick = { searchOpen = true }) {
                                    Icon(
                                        Icons.Default.Search,
                                        contentDescription = "搜索关注列表",
                                        tint = MaterialTheme.colorScheme.outline
                                    )
                                }
                            }
                        }
                    }
                    if (searchOpen) {
                        // 吸顶：往下翻结果时搜索框和「取消」始终在，不用滚回顶部才能退出
                        stickyHeader {
                            Surface(color = MaterialTheme.colorScheme.background) {
                                Column(Modifier.padding(start = 16.dp, end = 8.dp, bottom = 4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(
                                        value = query,
                                        onValueChange = { query = it },
                                        placeholder = { Text("搜索昵称 / 房间号 / 短号") },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.Search,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.outline,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        },
                                        trailingIcon = {
                                            IconButton(
                                                onClick = {
                                                    if (query.isNotEmpty()) query = "" else closeSearch()
                                                }
                                            ) {
                                                Icon(
                                                    Icons.Default.Close,
                                                    contentDescription = if (query.isNotEmpty()) "清空输入" else "关闭搜索",
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                                        modifier = Modifier
                                            .weight(1f)
                                            .focusRequester(searchFocus)
                                    )
                                    TextButton(onClick = closeSearch) { Text("取消") }
                                }
                                // 平台多、屏窄，chips 单行横向滚动，别让筛选区吃掉半屏
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FilterChip(
                                        selected = platformFilter == null,
                                        onClick = { platformFilter = null },
                                        label = { Text("全部平台") }
                                    )
                                    PlatformRegistry.all().forEach { p ->
                                        FilterChip(
                                            selected = platformFilter == p.id,
                                            onClick = {
                                                platformFilter = if (platformFilter == p.id) null else p.id
                                            },
                                            label = { Text(p.displayName) }
                                        )
                                    }
                                    FilterChip(
                                        selected = liveOnly,
                                        onClick = { liveOnly = !liveOnly },
                                        label = { Text("只看直播中") }
                                    )
                                    // 失效卡片平时混在列表里；这里给一个集中查看 / 清理的入口
                                    FilterChip(
                                        selected = missingOnly,
                                        onClick = { missingOnly = !missingOnly },
                                        label = { Text("只看失效") }
                                    )
                                    if (missingCount > 0) {
                                        MissingBadge(missingCount) { missingOnly = true }
                                    }
                                    // 分组筛选与平台筛选并列，用户不用进管理页就能切换
                                    FilterChip(
                                        selected = groupFilter == null,
                                        onClick = { groupFilter = null },
                                        label = { Text("全部分组") }
                                    )
                                    FilterChip(
                                        selected = groupFilter == "",
                                        onClick = { groupFilter = if (groupFilter == "") null else "" },
                                        label = { Text(GROUP_DEFAULT) }
                                    )
                                    groupNames.forEach { g ->
                                        FilterChip(
                                            selected = groupFilter == g,
                                            onClick = { groupFilter = if (groupFilter == g) null else g },
                                            label = { Text(g) }
                                        )
                                    }
                                    // 有筛选才出现，只清条件不关面板——和历史页的清空入口行为一致
                                    if (hasFilter) {
                                        TextButton(
                                            onClick = clearFilters,
                                            modifier = Modifier.heightIn(min = Dimens.MinTouch)
                                        ) { Text("清空筛选") }
                                    }
                                }
                            }
                            }
                        }
                    }
                    if (visible.isEmpty()) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "没有匹配的主播",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.outline
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "换个关键词，或放宽筛选条件",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    // 只清条件、不关搜索面板；关面板是「取消」按钮的事
                                    TextButton(onClick = clearFilters) { Text("清除筛选") }
                                    // 搜不到也可能是根本没关注：给一个直接去添加的口子
                                    TextButton(
                                        onClick = {
                                            closeSearch()
                                            addInitialText = null
                                            showAdd = true
                                        }
                                    ) { Text("添加关注") }
                                }
                            }
                        }
                    } else if (grouped == null) {
                        // 搜索中：平铺结果，不插分组头
                        items(visible, key = { it.id }) { s ->
                            StreamerCard(
                                s = s,
                                now = now,
                                onClick = { actionFor = s },
                                onLongClick = { actionFor = s }
                            )
                        }
                    } else {
                        // 非搜索：按分组分段，每组一个可折叠头
                        grouped.forEach { section ->
                            item(key = "group:${section.name}") {
                                GroupHeader(
                                    name = section.name,
                                    count = section.items.size,
                                    collapsed = section.name in collapsedGroups,
                                    onToggle = {
                                        collapsedGroups = if (section.name in collapsedGroups) {
                                            collapsedGroups - section.name
                                        } else {
                                            collapsedGroups + section.name
                                        }
                                    }
                                )
                            }
                            if (section.name !in collapsedGroups) {
                                items(section.items, key = { "s:${it.id}" }) { s ->
                                    StreamerCard(
                                        s = s,
                                        now = now,
                                        onClick = { actionFor = s },
                                        onLongClick = { actionFor = s }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        AddStreamerDialog(
            vm = vm,
            initialText = addInitialText,
            onDismiss = { showAdd = false; addInitialText = null }
        )
    }

    // 关注问候：命中配置的主播时弹一句专属台词
    egg?.let { e ->
        EasterEggDialog(e = e, onDismiss = { vm.consumeEgg() })
    }

    // 新版本提示：下载 → 进度 → 失败留在弹窗里可重试。
    // 弹窗的开关由本地状态控制而不是只看 UpdateState：失败后状态是 Failed，
    // 若仍按 Available 渲染，弹窗会在下载失败的一瞬间消失，用户什么提示都看不到。
    var updateDialogOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(updateState) {
        when (updateState) {
            is MainViewModel.UpdateState.Available -> updateDialogOpen = true
            is MainViewModel.UpdateState.Idle,
            is MainViewModel.UpdateState.UpToDate -> updateDialogOpen = false
            else -> Unit
        }
    }
    if (updateDialogOpen) {
        when (val st = updateState) {
            is MainViewModel.UpdateState.Available -> UpdateDialog(
                state = st,
                onDownload = { vm.downloadUpdate(st.info) },
                onCancelDownload = { vm.cancelDownload() },
                onDismiss = {
                    updateDialogOpen = false
                    vm.dismissUpdate()
                }
            )
            is MainViewModel.UpdateState.Failed -> UpdateFailedDialog(
                state = st,
                onRetry = { vm.retryUpdate() },
                onOpenReleases = { openLink(context, UpdateApi.RELEASES_PAGE) },
                onOpenBackup = {
                    updateDialogOpen = false
                    vm.dismissUpdate()
                    onOpenSettings()
                },
                onDismiss = {
                    updateDialogOpen = false
                    vm.dismissUpdate()
                }
            )
            else -> Unit
        }
    }

    // 主播操作面板（底部弹出）
    actionFor?.let { s ->
        StreamerActionSheet(
            s = s,
            onOpen = { vm.openRoom(s); actionFor = null },
            onCopy = {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("直播间", s.roomUrl))
                actionFor = null
                vm.notify("已复制直播间链接")
            },
            onStats = if (s.platformId == "bilibili") {
                {
                    actionFor = null
                    onOpenStats(s.anchorId.toLongOrNull() ?: 0L)
                }
            } else null,
            enabledBusy = enabledBusy,
            onToggleEnabled = {
                scope.launch {
                    enabledBusy = true
                    val err = vm.setStreamerEnabled(s, !s.enabled)
                    enabledBusy = false
                    actionFor = null
                    vm.notify(
                        err ?: if (s.enabled) "已暂停「${s.nickname}」，不再检测与提醒"
                        else "已恢复「${s.nickname}」"
                    )
                }
            },
            onMoveGroup = {
                moveFor = s
                actionFor = null
            },
            onRemove = { actionFor = null; pendingDelete = s },
            onDismiss = { actionFor = null }
        )
    }

    moveFor?.let { s ->
        MoveGroupDialog(
            streamer = s,
            groups = groupNames,
            onPick = { name ->
                vm.setGroup(s, name)
                moveFor = null
                vm.notify(if (name.isEmpty()) "已移到${GROUP_DEFAULT}" else "已移到「$name」")
            },
            onCreate = { raw ->
                scope.launch {
                    val name = vm.createGroup(raw, moveStreamer = s)
                    moveFor = null
                    if (name == null) vm.notify("分组名不能为空，且不超过 24 个字")
                    else vm.notify("已新建分组「$name」并移入")
                }
            },
            onDismiss = { moveFor = null }
        )
    }

    pendingDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("移除关注") },
            // 这里有 snackbar 撤销，所以不写「不可撤销」；但要说清历史记录会保留，
            // 和分组页的移除确认口径一致
            text = { Text("不再关注「${s.nickname}」？开播历史会保留，删错了还能在提示里撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.remove(s)
                        pendingDelete = null
                        // 误删成本不低（要重新解析添加），给一次后悔机会
                        scope.launch {
                            val r = snackbar.showSnackbar(
                                message = "已移除「${s.nickname}」",
                                actionLabel = "撤销",
                                duration = SnackbarDuration.Short
                            )
                            if (r == SnackbarResult.ActionPerformed) vm.restore(s)
                        }
                    }
                ) { Text("移除") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } }
        )
    }
}

/**
 * 平台附注里可搜索的号码。
 *
 * B 站短号（如「短号 510」）既不在 displayId（真实房间号）也不在 anchorId（uid）里，
 * 只存在 note 中；而 note 同时装着「轮播中」、斗鱼分区名等说明，照单全搜会让
 * 「影之刃零」这类词把整组主播翻出来。所以只认「短号 <纯数字>」这一段。
 */
internal fun shortIdFromNote(note: String): String? =
    note.trim()
        .takeIf { it.startsWith("短号 ") }
        ?.removePrefix("短号 ")
        ?.trim()
        ?.takeIf { it.isNotBlank() && it.all { c -> c.isDigit() } }

/** 搜索命中：昵称 / 房间号 / 平台内标识 / B 站短号，任一子串命中即可。 */
internal fun matchesSearchQuery(
    query: String,
    nickname: String,
    displayId: String,
    anchorId: String,
    note: String
): Boolean {
    val q = query.trim()
    if (q.isBlank()) return true
    return nickname.contains(q, ignoreCase = true) ||
        displayId.contains(q, ignoreCase = true) ||
        anchorId.contains(q, ignoreCase = true) ||
        (shortIdFromNote(note)?.contains(q, ignoreCase = true) == true)
}

/**
 * 「只看失效」筛选谓词。
 *
 * 抽成纯函数是为了能单测：失效卡片的判定（missing 字段）由检测引擎写入，
 * UI 这里只负责「要不要参与筛选」，别再写第二套判断。
 */
internal fun matchesMissingFilter(missingOnly: Boolean, missing: Boolean): Boolean =
    !missingOnly || missing

/**
 * 主页顶部的一句状态。
 *
 * 跳过检测时（没网 / 「仅 Wi-Fi」下不是 Wi-Fi）这里原来仍写「N 位都很安静」，
 * 用户会以为已经检测过、只是没人开播——实际一次请求都没发。
 * 所以跳过原因存在时改口「等待网络 / 等待 Wi-Fi」，且绝不说「安静」。
 */
/**
 * 把（已按 group 排序的）可见主播切成「分组 → 成员」段落。
 *
 * 输入依赖 StreamerDao.observeAllGrouped 的排序：group 升序（空串=未分组排最前），
 * 所以按首次出现顺序分段即可，无需再排序。纯函数便于单测锁住「未分组在前、组内不丢人」。
 */
internal data class GroupSection(val name: String, val items: List<StreamerEntity>)

internal fun groupVisible(list: List<StreamerEntity>): List<GroupSection> {
    if (list.isEmpty()) return emptyList()
    val out = ArrayList<GroupSection>()
    var currentName: String? = null
    var current = ArrayList<StreamerEntity>()
    for (s in list) {
        val key = s.group
        if (currentName == null || key != currentName) {
            if (currentName != null) out.add(GroupSection(currentName, current))
            currentName = key
            current = ArrayList()
        }
        current.add(s)
    }
    if (currentName != null) out.add(GroupSection(currentName, current))
    return out
}

/** 分组头的显示名：空串显示「默认」。 */
internal fun groupLabel(name: String): String = if (name.isEmpty()) GROUP_DEFAULT else name

/** 未分组在界面上的叫法。用户对「未分组」无感，叫「默认」更符合直觉。 */
internal const val GROUP_DEFAULT = "默认"

internal fun homeStatusLine(
    monitoring: Boolean,
    total: Int,
    liveCount: Int,
    pausedCount: Int,
    skip: MonitorEngine.SkipReason?
): String = buildString {
    append(if (monitoring) "监控中" else "已暂停")
    append(" · ")
    when {
        // 服务没跑时「等待网络」没有意义，「已暂停」本身就是原因
        monitoring && skip == MonitorEngine.SkipReason.WIFI_ONLY ->
            append("等待 Wi-Fi · $total 位待检测")
        monitoring && skip == MonitorEngine.SkipReason.NO_NETWORK ->
            append("等待网络 · $total 位待检测")
        total == 0 && pausedCount == 0 -> append("暂无关注")
        total == 0 -> append("全部已暂停")
        liveCount > 0 -> append("$liveCount / $total 位正在直播")
        else -> append("$total 位都很安静")
    }
    // 暂停数不再拼进主行：窄屏上「监控中 · 11/11 位正在直播 · 1 位已暂停」会折行，
    // 第二行被标题栏图标压住。改由标题栏末尾的徽标单独显示。
}

/** 暂停数徽标；total=0 时主行已说「全部已暂停」，别重复 */
internal fun homePausedBadge(pausedCount: Int, total: Int): String? =
    if (pausedCount > 0 && total > 0) "$pausedCount 位暂停" else null

/** 长房间号/抖音号在卡片里折叠显示，完整 ID 在操作面板里看 */
internal fun briefDisplayId(id: String): String =
    // 12 位以内是常见房间号（B 站 10 位、斗鱼/虎牙 8~9 位），原样显示；
    // 超过 12 位基本是抖音那种长号，才折叠。
    if (id.length <= 12) id else "${id.take(4)}…${id.takeLast(4)}"

/** 顶部渐变区：标题 + 概览 + 刷新/设置 */
@Composable
private fun HeroHeader(
    total: Int,
    liveCount: Int,
    /** 已暂停的关注数，单独提示，避免和「正在监控」混在一起 */
    pausedCount: Int = 0,
    monitoring: Boolean,
    /** 最近一轮被跳过的原因；非空说明检测没真正跑，状态行要改口 */
    skip: MonitorEngine.SkipReason? = null,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(cs.primaryContainer.copy(alpha = 0.85f), cs.background)
                )
            )
            .padding(start = Dimens.SpaceL, end = Dimens.SpaceS, top = Dimens.SpaceM, bottom = Dimens.SpaceM)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "开播提醒",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.onPrimaryContainer
                )
                Spacer(Modifier.height(Dimens.SpaceS))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 跳过时检测实际没在跑，绿点会误导；用灰点 + 文字说明
                    Dot(
                        color = if (monitoring && skip == null) StatusColors.success() else cs.outline,
                        size = 7
                    )
                    Spacer(Modifier.width(Dimens.SpaceS))
                    Text(
                        homeStatusLine(monitoring, total, liveCount, pausedCount, skip),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onPrimaryContainer.copy(alpha = 0.72f),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    // 暂停数降级成小徽标：主行不再折行被右侧图标压住
                    homePausedBadge(pausedCount, total)?.let { badge ->
                        Spacer(Modifier.width(Dimens.SpaceXS))
                        Surface(
                            shape = Dimens.ShapePill,
                            color = cs.outline.copy(alpha = 0.14f)
                        ) {
                            Text(
                                badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onPrimaryContainer.copy(alpha = 0.82f),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            IconButton(onClick = onRefresh, enabled = !refreshing) {
                if (refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = cs.onPrimaryContainer
                    )
                } else {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = "立即检测",
                        tint = cs.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                }
            }
            // 历史入口图标化：H 代表 History，比文字更紧凑，统一放标题栏
            // 字母对 TalkBack 没意义，补语义标签
            IconButton(onClick = onOpenHistory, modifier = Modifier.semantics { contentDescription = "查看开播历史" }) {
                Text(
                    "H",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.onPrimaryContainer.copy(alpha = 0.8f)
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(
                    Icons.Default.Settings,
                    contentDescription = "设置",
                    tint = cs.onPrimaryContainer.copy(alpha = 0.8f)
                )
            }
        }
    }
}

/** 单行监控条 */
@Composable
private fun MonitorBar(
    enabled: Boolean,
    intervalSec: Int,
    /** 含网络倍数/免打扰后的真实间隔（秒） */
    effectiveSec: Int,
    lastCheck: Long,
    failedCount: Int,
    onToggle: (Boolean) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = Dimens.ShapeMedium,
        colors = CardDefaults.cardColors(containerColor = cardSurface(0.55f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = Dimens.SpaceL, end = Dimens.SpaceS, top = Dimens.SpaceS, bottom = Dimens.SpaceS),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                // 压成一行：标题「后台检测已开启」和顶部状态行语义重复，白占一整行高度。
                // 间隔仍显示含网络倍数/免打扰后的真实值，避免界面说 2 分钟、实际 6 分钟。
                Text(
                    buildString {
                        append(if (enabled) "后台检测中" else "后台检测已关闭")
                        append(" · 每 ${formatInterval(effectiveSec)}")
                        if (effectiveSec > intervalSec) append("（基础 ${intervalSec}s）")
                        append(" · 上次 ${Format.relative(lastCheck)}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (enabled && failedCount > 0) {
                    Spacer(Modifier.height(Dimens.SpaceXS))
                    // 检测异常用琥珀色（规范），说清「还在重试」和「不会提醒」的区别
                    Text(
                        "$failedCount 位主播信息获取失败，正在自动重试；连续失败会标为「失效」",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusColors.warning()
                    )
                }
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = cs.primary
                )
            )
        }
    }
}

@Composable
private fun NoticeCard(text: String, action: String, onAction: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.09f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            TextButton(onClick = onAction) {
                Text(action, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyState(
    onAdd: () -> Unit,
    canNotify: Boolean,
    batteryFree: Boolean,
    onNotify: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 56.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(CircleShape)
                .background(cs.primaryContainer.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.Notifications,
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = cs.primary.copy(alpha = 0.85f)
            )
        }
        Spacer(Modifier.height(18.dp))
        Text("还没有关注的主播", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            "粘贴 B站 / 抖音 / 斗鱼 / 虎牙的直播间链接或房间号就行",
            style = MaterialTheme.typography.bodySmall,
            color = cs.outline,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp
        )
        Spacer(Modifier.height(20.dp))
        // 空列表不再只是说明文字：直接给出第一步动作
        Button(
            onClick = onAdd,
            modifier = Modifier.heightIn(min = Dimens.MinTouch)
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("添加第一个主播")
        }
        Spacer(Modifier.height(18.dp))
        // 权限三态复用设置页的判断与跳转，不在这里另写一套
        Text(
            "让提醒稳定送达，这三项建议都放开：",
            style = MaterialTheme.typography.labelSmall,
            color = cs.outline
        )
        Spacer(Modifier.height(2.dp))
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            PermissionHint("通知权限", if (canNotify) "已开启" else "未开启", canNotify) {
                NotificationHelper.openNotificationSettings(context)
            }
            PermissionHint("电池优化", if (batteryFree) "已忽略" else "未忽略", batteryFree) {
                if (!AutoStartHelper.requestIgnoreBatteryOptimizations(context)) {
                    onNotify("已忽略电池优化，无需再设置")
                }
            }
            // 系统没有统一入口，只能引导用户自己去系统里确认
            PermissionHint("自启动", "需在系统里确认", null) {
                val hit = AutoStartHelper.openAutoStartSettings(context)
                onNotify(
                    if (hit) "在列表里允许本应用自启动"
                    else "已打开应用详情，在「自启动 / 后台运行」里允许本应用"
                )
            }
        }
    }
}

/** 空态里的权限小提示：ok 为 null 表示系统没有可查询的状态（自启动） */
@Composable
private fun PermissionHint(label: String, value: String, ok: Boolean?, onAction: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val color = when (ok) {
        true -> cs.outline
        false -> cs.error
        null -> cs.outline
    }
    TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 36.dp)) {
        Text("$label · $value", style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StreamerCard(
    s: StreamerEntity,
    now: Long,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    // 暂停的卡片一律不显示「直播中」高亮，避免看起来还在被监控
    val live = s.enabled && s.isLive && !s.missing
    val shape = Dimens.ShapeMedium
    val haptic = LocalHapticFeedback.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.SpaceL, vertical = Dimens.SpaceXS)
            .clip(shape)
            .alpha(if (s.enabled) 1f else 0.62f)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                }
            ),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = if (live) StatusColors.live().copy(alpha = 0.055f) else cardSurface(0.4f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = if (live) androidx.compose.foundation.BorderStroke(1.dp, StatusColors.live().copy(alpha = 0.22f)) else null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Dimens.SpaceM, vertical = Dimens.SpaceM),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AvatarWithBadge(s = s, live = live)
            Spacer(Modifier.width(Dimens.SpaceM))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        s.nickname,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(Dimens.SpaceS))
                    StatusPill(s)
                }
                Spacer(Modifier.height(Dimens.SpaceXS))
                Text(
                    buildString {
                        append(PlatformRegistry.get(s.platformId)?.displayName ?: s.platformId)
                        append(" · ")
                        // 长号折叠成「前4…后4」，完整 ID 在操作面板里复制；搜索仍按完整号匹配
                        append(briefDisplayId(s.displayId))
                        // 平台附注（B 站「轮播中」、斗鱼分区名）：不显示的话，
                        // 轮播直播间会被当成「未开播」，用户看不出为什么
                        if (s.note.isNotBlank()) {
                            append(" · ")
                            append(s.note)
                        }
                        if (s.missing) append(" · 已失效")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (s.note.isNotBlank() && !s.isLive) cs.onSurface.copy(alpha = 0.7f) else cs.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (s.title.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        s.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface.copy(alpha = 0.86f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(Dimens.SpaceS))
                TimeLine(s = s, now = now)
            }
            // 显式的管理入口：不再依赖用户猜「长按」或点卡片
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
                modifier = Modifier.size(Dimens.MinTouch)
            ) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = "管理「${s.nickname}」",
                    tint = cs.outline
                )
            }
        }
    }
}

/** 时间信息行：开播中显示已播时长；未开播显示距上次开播多久 + 具体时刻 */
@Composable
private fun TimeLine(s: StreamerEntity, now: Long) {
    val cs = MaterialTheme.colorScheme
    Column {
        when {
            s.missing -> Text(
                "⚠ ${s.lastError?.let(::describeNetworkMessage) ?: "主播或直播间不存在"}",
                style = MaterialTheme.typography.labelSmall,
                color = StatusColors.warning(),
                // 接口报错文案长度不可控，不限行会把整张卡片撑高
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            s.errorCount >= 3 -> Text(
                "⚠ ${s.lastError?.let(::describeNetworkMessage) ?: "检测异常"}（连续 ${s.errorCount} 次）",
                style = MaterialTheme.typography.labelSmall,
                color = StatusColors.warning(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            s.isLive -> {
                val playedMs = if (s.liveStartAt > 0) now - s.liveStartAt * 1000L else 0L
                val showSpan = playedMs in 0..(20L * 3_600_000L)
                // 合成一行：开播时刻 + 已播时长，去掉「已播 X · Y 开播」的重复叙述
                Text(
                    buildString {
                        if (showSpan) append("已播 ${Format.span(playedMs)}")
                        else append("直播中")
                        // 真实开播时刻仍保留；系统校时/接口脏数据可能给出未来时刻，
                        // 那时「已播」被 showSpan 隐藏，再说「X 开播」就是自相矛盾
                        if (s.liveStartAt > 0L && s.liveStartAt * 1000L <= now) {
                            append("（${Format.clock(s.liveStartAt * 1000L)} 开播）")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = StatusColors.live(),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            s.lastLiveStartAt > 0 -> {
                val rel = Format.sinceSec(s.lastLiveStartAt)
                val abs = Format.dateTime(s.lastLiveStartAt * 1000L)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "上次开播 $rel",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.outline
                    )
                    if (rel != abs) {
                        Text(
                            "  ·  $abs",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.outline.copy(alpha = 0.62f)
                        )
                    }
                }
            }

            else -> Text(
                "暂无开播记录",
                style = MaterialTheme.typography.labelSmall,
                color = cs.outline
            )
        }

        // 失败 1~2 次时状态仍是「未开播」，不补一句用户会以为一切正常（3 次以上上面已标红）
        if (!s.missing && s.errorCount in 1..2) {
            Spacer(Modifier.height(2.dp))
            Text(
                "上次检测失败 ${s.errorCount} 次 · ${s.lastError?.let(::describeNetworkMessage) ?: "网络异常"}",
                style = MaterialTheme.typography.labelSmall,
                color = cs.error.copy(alpha = 0.7f)
            )
        }
    }
}

/** 头像 + 平台官方 logo 徽标 + 开播呼吸光环 */
@Composable
private fun AvatarWithBadge(s: StreamerEntity, live: Boolean) {
    val cs = MaterialTheme.colorScheme
    val pulse = if (live) {
        val transition = rememberInfiniteTransition(label = "pulse")
        val a by transition.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.75f,
            animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
            label = "alpha"
        )
        a
    } else 0f

    Box {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(cs.surface)
                .then(
                    if (live) Modifier.border(2.dp, StatusColors.live().copy(alpha = pulse), CircleShape)
                    else Modifier.border(1.dp, cs.outlineVariant, CircleShape)
                ),
            contentAlignment = Alignment.Center
        ) {
            AvatarImage(url = s.avatarUrl, name = s.nickname, size = 48.dp)
        }
        // 平台官方 logo 徽标
        val iconRes = platformIconRes(s.platformId)
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(20.dp)
                .clip(CircleShape)
                .background(cs.background)
                .border(2.dp, cs.background, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (iconRes != null) {
                Image(
                    painter = painterResource(iconRes),
                    contentDescription = PlatformRegistry.get(s.platformId)?.displayName,
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(platformAccent(s.platformId))
                )
            }
        }
    }
}

@Composable
private fun StatusPill(s: StreamerEntity) {
    val (color, text) = when {
        !s.enabled -> StatusColors.neutral() to "已暂停"   // 暂停=弱化
        s.missing -> StatusColors.neutral() to "失效"      // 失效=弱化，不与异常混淆
        s.isLive -> StatusColors.live() to "直播中"        // 直播=珊瑚红
        s.errorCount >= 3 -> StatusColors.warning() to "异常" // 异常=琥珀
        else -> StatusColors.neutral() to "未开播"         // 未开播=中性灰
    }
    Surface(color = color.copy(alpha = 0.12f), shape = Dimens.ShapePill) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Dot(color = color, size = 5)
            Spacer(Modifier.width(4.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun Dot(color: Color, size: Int) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(color)
    )
}

/** 可折叠的分组头。点击整行切换折叠；显示组名与成员数。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupHeader(
    name: String,
    count: Int,
    collapsed: Boolean,
    onToggle: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            // 分组头降饱和：原先 0.45 的实色块比直播卡片还抢眼，压到 0.22 只留结构提示
            .background(cs.secondaryContainer.copy(alpha = 0.22f))
            .combinedClickable(onClick = onToggle)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            groupLabel(name),
            style = MaterialTheme.typography.titleSmall,
            color = cs.onSecondaryContainer,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            "$count 位",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSecondaryContainer.copy(alpha = 0.75f)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            if (collapsed) "▸" else "▾",
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSecondaryContainer
        )
    }
}

/** 移动分组弹窗：选现有组 / 未分组，或新建一个组并把该主播移进去。 */
@Composable
private fun MoveGroupDialog(
    streamer: StreamerEntity,
    groups: List<String>,
    onPick: (String) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移动「${streamer.nickname}」到分组") },
        text = {
            // 分组多时限定高度可滚动，别把「新建分组」输入框挤出屏幕
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                // 未分组 + 已有组
                listOf("" to GROUP_DEFAULT).plus(groups.map { it to groupLabel(it) }).forEach { (key, label) ->
                    TextButton(
                        onClick = { onPick(key) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.MinTouch)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (key == streamer.group) "$label  ✓（当前）" else label,
                                modifier = Modifier.weight(1f),
                                textAlign = TextAlign.Start
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("或新建分组") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    onClick = { if (newName.isNotBlank()) onCreate(newName) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.MinTouch)
                ) { Text("新建并移入", modifier = Modifier.fillMaxWidth()) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 筛选区里的失效计数徽标：数字本身就是「可以清理一下」的提示，点一下直接筛出来 */
@Composable
private fun MissingBadge(count: Int, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
        contentColor = MaterialTheme.colorScheme.error,
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
    ) {
        Text(
            "失效 $count",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StreamerActionSheet(
    s: StreamerEntity,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
    /** 仅 B 站主播有数据可看，其余平台传 null 时不显示入口 */
    onStats: (() -> Unit)?,
    enabledBusy: Boolean,
    onToggleEnabled: () -> Unit,
    onMoveGroup: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val platform = PlatformRegistry.get(s.platformId)?.displayName ?: s.platformId
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = cs.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.SpaceL)
                .padding(bottom = Dimens.SpaceXL),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)
        ) {
            // ① 主播信息
            Text(s.nickname, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$platform · ${s.displayId} · 分组：${groupLabel(s.group)}",
                style = MaterialTheme.typography.labelSmall, color = cs.outline)

            Spacer(Modifier.height(Dimens.SpaceS))
            // ② 主要操作
            SheetAction("打开直播间", Icons.AutoMirrored.Filled.Send, onOpen)
            SheetAction("复制直播间链接", Icons.AutoMirrored.Filled.List, onCopy)
            if (onStats != null) SheetAction("粉丝走势与数据", Icons.Default.Star, onStats)

            Spacer(Modifier.height(Dimens.SpaceS))
            // ③ 关注管理
            SheetAction(
                if (enabledBusy) "正在处理…" else if (s.enabled) "暂停关注" else "恢复关注",
                Icons.Default.Check,
                onToggleEnabled,
                enabled = !enabledBusy,
                color = if (s.enabled) cs.onSurface else StatusColors.success()
            )
            SheetAction("移动分组 / 新建分组", Icons.AutoMirrored.Filled.List, onMoveGroup)
            if (!s.enabled) {
                Text("已暂停：保留卡片，但不再检测、不再提醒",
                    style = MaterialTheme.typography.labelSmall, color = StatusColors.muted(),
                    modifier = Modifier.padding(horizontal = Dimens.SpaceM, vertical = Dimens.SpaceXS))
            }
            if (s.missing) {
                // 失效卡片单独说明：这一项是来清理的，不是误删正常关注
                Text("该主播 / 房间已不存在，移除可清理列表",
                    style = MaterialTheme.typography.labelSmall, color = StatusColors.muted(),
                    modifier = Modifier.padding(horizontal = Dimens.SpaceM, vertical = Dimens.SpaceXS))
            }
            // 移除是危险操作：单独分隔并以错误色突出，仍保留二次确认（在调用处）
            HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.SpaceS), color = cs.outlineVariant)
            SheetAction(
                if (s.missing) "移除失效主播" else "移除关注",
                Icons.Default.Delete,
                onRemove,
                color = cs.error
            )
        }
    }
}

@Composable
private fun SheetAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    TextButton(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.MinTouch)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = color)
            Spacer(Modifier.width(Dimens.SpaceM))
            Text(label, color = color, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddStreamerDialog(
    vm: MainViewModel,
    onDismiss: () -> Unit,
    /** 非空表示来自系统分享：预填文案并显示提取结果，仍要用户确认才添加 */
    initialText: String? = null
) {
    var text by remember { mutableStateOf(initialText.orEmpty()) }
    var forced by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    /** 非空 = 已识别出主播，切到确认界面；此时还没有写库 */
    var ready by remember { mutableStateOf<MainViewModel.AddResult.Ready?>(null) }
    val scope = rememberCoroutineScope()
    // 对话框已经开着时又收到一次分享：换成新文案并退回输入步骤
    LaunchedEffect(initialText) {
        if (!initialText.isNullOrBlank()) {
            text = initialText
            ready = null
            error = null
        }
    }

    val pending = ready
    AlertDialog(
        // 请求进行中点外部/返回键会让协程被取消、添加静默中断，busy 时直接忽略
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (pending == null) "添加关注" else "确认添加") },
        text = {
            if (pending == null) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it; error = null },
                        label = { Text("链接 / 直播间号 / 分享文案") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("可直接粘贴App分享出来的整段文案") }
                    )
                    // 实时识别预览：粘贴后立刻知道会被解析成哪个平台，粘错马上能看到
                    val extracted = remember(text) {
                        val t = text.trim()
                        if (t.isBlank()) "" else ShareText.extract(t)
                    }
                    val detected = remember(extracted, forced) {
                        // 委托属性不能直接智能转换，先取一次局部值
                        val forcedId = forced
                        when {
                            extracted.isBlank() -> null
                            // 手动指定平台优先：切到「抖音」时也要能给出抖音的提示，不能只看自动识别
                            forcedId != null -> PlatformRegistry.get(forcedId)
                            else -> PlatformRegistry.detect(extracted)
                        }
                    }
                    val detectedName = detected?.displayName
                    if (initialText != null) {
                        Text(
                            "来自分享，已自动提取；确认无误再点「识别主播」",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (detectedName != null) {
                        Text(
                            "已识别：$detectedName" +
                                if (extracted != text.trim()) " · $extracted" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = okColor(),
                            maxLines = 2
                        )
                    }
                    // 抖音号要靠「正在直播」的页面才解析得出来；先讲清楚，别等点了识别才报错
                    if (detected?.id == "douyin" && text.trim().length < 15) {
                        Text(
                            "抖音号需要主播正在直播才能解析；也可以直接粘贴直播间链接",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 2
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        // 「自动」单独一行：最常用，放最上面
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PlatformChip("自动", forced == null) { forced = null }
                        }
                        // 手动指定平台换行显示在「自动」下面。用 FlowRow 而不是 Row：
                        // 窄屏（≤360dp）四个 chip 一行放不下，Row 会把尾部直接裁掉。
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PlatformChip("B站", forced == "bilibili") { forced = "bilibili" }
                            PlatformChip("抖音", forced == "douyin") { forced = "douyin" }
                            PlatformChip("斗鱼", forced == "douyu") { forced = "douyu" }
                            PlatformChip("虎牙", forced == "huya") { forced = "huya" }
                        }
                    }
                    if (busy) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("正在获取主播信息…", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ReadyBody(pending)
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (pending == null) {
                TextButton(
                    enabled = text.isNotBlank() && !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            when (val r = vm.resolve(text.trim(), forced)) {
                                is MainViewModel.AddResult.Ready -> ready = r
                                is MainViewModel.AddResult.Error -> error = r.message
                                else -> Unit
                            }
                            busy = false
                        }
                    }
                ) { Text(if (busy) "识别中…" else "识别主播") }
            } else {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            when (val r = vm.confirmAdd(pending.entity)) {
                                is MainViewModel.AddResult.Success -> onDismiss()
                                is MainViewModel.AddResult.Error -> {
                                    // 落库被拒（多半是别处已经加过）就退回输入步骤并说明原因
                                    error = r.message
                                    ready = null
                                }
                                else -> Unit
                            }
                            busy = false
                        }
                    }
                ) { Text(if (busy) "添加中…" else "确认添加") }
            }
        },
        dismissButton = {
            if (pending == null) {
                TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
            } else {
                TextButton(enabled = !busy, onClick = { ready = null }) { Text("返回修改") }
            }
        }
    )
}

/** 确认添加时的「这是谁」卡片：平台、昵称、ID、当前状态，最后才是确认按钮 */
@Composable
private fun ReadyBody(r: MainViewModel.AddResult.Ready) {
    val cs = MaterialTheme.colorScheme
    // 确认页展示的是 displayId（B 站/斗鱼/虎牙为房间号、抖音为抖音号），
    // B 站的 anchorId 才是 UID——两者不是一个号，别把房间号标成 UID。
    val idLabel = when (r.entity.platformId) {
        "bilibili" -> "房间号"
        "douyin" -> "抖音号"
        else -> "房间号"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            r.platformName,
            style = MaterialTheme.typography.labelLarge,
            color = cs.primary,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.width(8.dp))
        Surface(
            color = cs.primaryContainer,
            contentColor = cs.onPrimaryContainer,
            shape = RoundedCornerShape(50)
        ) {
            Text(
                "识别成功",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        AvatarImage(
            url = r.entity.avatarUrl,
            name = r.entity.nickname,
            size = 46.dp,
            bg = cs.surfaceVariant
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                r.entity.nickname,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                buildString {
                    append("$idLabel：${r.displayId}")
                    r.roomNo?.let { append(" · 房间号：$it") }
                },
                style = MaterialTheme.typography.labelSmall,
                color = cs.outline,
                maxLines = 2
            )
        }
    }
    Text(
        when {
            r.isLive && r.liveTitle.isNotBlank() -> "正在直播：${r.liveTitle}"
            r.isLive -> "正在直播"
            else -> "当前未开播"
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (r.isLive) StatusColors.live() else cs.outline,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
    Text(
        "将关注该主播，后台开始检测开播状态。",
        style = MaterialTheme.typography.labelSmall,
        color = cs.outline
    )
}

/**
 * 圆形头像。底层先画昵称首字，图片没地址或加载失败时自然露出来，
 * 不会再出现「网络一差就是一块空白圆」。
 */
@Composable
private fun AvatarImage(
    url: String?,
    name: String,
    size: Dp,
    bg: Color = Color.Transparent,
    textStyle: TextStyle? = null
) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Text(
            name.take(1),
            style = textStyle ?: MaterialTheme.typography.titleMedium,
            color = cs.outline
        )
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun PlatformChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) }
    )
}

/** 关注问候弹窗：一句台词 + 落款 */
@Composable
private fun EasterEggDialog(e: EasterEggs.Egg, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(cs.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✦", style = MaterialTheme.typography.labelMedium, color = cs.onSecondaryContainer)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "专属问候",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "「${e.text}」",
                    style = MaterialTheme.typography.bodyLarge,
                    lineHeight = 27.sp,
                    textAlign = TextAlign.Center,
                    color = cs.onSurface
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "— ${e.nickname}",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.outline
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("收下") }
        }
    )
}

/** 新版本提示：版本对照 + 更新日志；点「立即更新」后原地变成下载进度 */
@Composable
private fun UpdateDialog(
    state: MainViewModel.UpdateState.Available,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val info = state.info
    AlertDialog(
        // 下载中禁止点外部关闭，但保留「取消下载」按钮——此前零按钮、返回键也无效，
        // 下载卡住时用户完全没法退出。取消走 VM 的 cancelDownload()，会清半截 .part。
        onDismissRequest = { if (!state.downloading) onDismiss() },
        title = { Text(if (state.downloading) "正在更新" else "发现新版本") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "当前 v${com.example.livenotify.BuildConfig.VERSION_NAME} → v${info.versionName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.primary
                )
                if (state.downloading) {
                    LinearProgressIndicator(
                        progress = { state.percent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        progressText(state.percent, state.doneBytes, state.totalBytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.outline
                    )
                } else {
                    NotesBox(ReleaseNotes.format(info.notes))
                    Text(
                        packageLine(info.sizeBytes, info.publishedAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.outline
                    )
                    Text(
                        "点「以后再说」后，这个版本不再自动提醒；仍可在设置页手动检查。",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.outline
                    )
                }
            }
        },
        confirmButton = {
            if (state.downloading) {
                TextButton(onClick = onCancelDownload) { Text("取消下载") }
            } else {
                TextButton(onClick = onDownload) { Text("立即更新") }
            }
        },
        dismissButton = {
            if (!state.downloading) TextButton(onClick = onDismiss) { Text("以后再说") }
        }
    )
}

/**
 * 更新失败。
 *
 * 失败原因决定给哪条出路：网络/校验问题重试就够；签名不一致重试一百次也装不上，
 * 只能先导备份再卸载重装，所以按钮换成「去导出备份」。
 */
@Composable
private fun UpdateFailedDialog(
    state: MainViewModel.UpdateState.Failed,
    onRetry: () -> Unit,
    onOpenReleases: () -> Unit,
    onOpenBackup: () -> Unit,
    onDismiss: () -> Unit
) {
    val signature = state.failure == MainViewModel.UpdateFailure.Signature
    val canRetry = state.failure.retryable && state.info != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (signature) "无法覆盖安装" else "更新没有完成") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(state.message, style = MaterialTheme.typography.bodyMedium)
                if (signature) {
                    Text(
                        "卸载重装后，把刚导出的备份导入，关注列表与设置都会恢复。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        },
        confirmButton = {
            when {
                signature -> TextButton(onClick = onOpenBackup) { Text("去导出备份") }
                canRetry -> TextButton(onClick = onRetry) { Text("重试") }
                else -> TextButton(onClick = onOpenReleases) { Text("打开 Releases") }
            }
        },
        dismissButton = {
            Row {
                if (signature) TextButton(onClick = onOpenReleases) { Text("打开 Releases") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        }
    )
}

/** 设置页/弹窗里的外链跳转：交给系统选浏览器或 GitHub 客户端 */
private fun openLink(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
