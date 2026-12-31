package com.example.livenotify.bili

import com.example.livenotify.util.JsonWriter
import com.example.livenotify.util.MiniJson
import java.io.File
import java.util.UUID
import java.util.Calendar

/**
 * 一天一个点的粉丝 / 舰长快照。
 *
 * [dayMs] 一律是「当地时区当天 00:00:00.000」的毫秒值，由 [StatsHistory.dayStart] 产出；
 * 这里不存时区，也不存日期字符串——换时区后同一天不会二次分裂成两条，
 * 曲线断一天比多出一条重复点更容易解释。
 */
internal data class StatsPoint(val dayMs: Long, val follower: Int, val guards: Int)

/**
 * 统计页的本地按天历史。
 *
 * 原来的粉丝 / 舰长曲线来自第三方社区数据源，那个站关掉之后只能自己攒：
 * 每次打开统计页用官方接口取一次「当天当前值」，然后覆盖写入当天那一格。
 * 所以这里全是纯函数 + 一个极简落盘，不碰网络、不碰 androidx，JVM 单测能整条跑到。
 *
 * 数值口径（明确写死，别在别处再猜一次）：
 *  - [StatsPoint.follower] / [StatsPoint.guards] 是业务原值，负数、异常大的值都**原样保留**，
 *    本模块不做裁剪也不做归零——真要兜底是 UI 层的事，存储层擅自改数会让「少了几个人」
 *    这种真实波动被抹掉，反而更难排查。
 *  - 同一个 [StatsPoint.dayMs] 只允许一条，后写覆盖先写。
 */
internal object StatsHistory {

    /** 最多保留的天数（两年）。再多也没人看，文件还白占空间。 */
    const val MAX_DAYS = 730

    private const val DAY_MS = 86_400_000L

    /**
     * 把时间戳规整到当地时区当天 00:00:00.000 的毫秒值。
     *
     * 用 [Calendar] 而不是 `ts - ts % 86400000`：后者算的是 UTC 日界，
     * 东八区会把每天的分界落在早上 8 点，跨天判断整个错位。
     * 夏令时地区相邻两天的差值会是 23 或 25 小时，这属于正常现象，
     * 所以调用方**不要**假设「下一天 = 今天 + 86400000」。
     */
    fun dayStart(ts: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = ts
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * 同一天只保留一条（新值覆盖旧值）；结果按 [StatsPoint.dayMs] 升序；
     * 最多保留最近 [MAX_DAYS] 条（超出时丢最旧的）。
     *
     * 只按 dayMs 精确去重，不重新规整时间戳：入参若是没走 [dayStart] 的原始时刻，
     * 会当成不同的天各存一条。调用方拿 [dayStart] 的值传进来即可。
     */
    fun upsert(existing: List<StatsPoint>, point: StatsPoint): List<StatsPoint> {
        // LinkedHashMap 先按出现顺序吞掉重复的 dayMs（后来的赢），再统一排序
        val merged = LinkedHashMap<Long, StatsPoint>(existing.size + 1)
        for (p in existing) merged[p.dayMs] = p
        merged[point.dayMs] = point
        val ordered = merged.values.sortedBy { it.dayMs }
        return if (ordered.size > MAX_DAYS) ordered.subList(ordered.size - MAX_DAYS, ordered.size).toList() else ordered
    }

    /**
     * 序列化为单行 JSON：`[{"dayMs":1735660800000,"follower":1234,"guards":56}]`。
     *
     * 字段名固定 dayMs / follower / guards，别改——外面已经有代码按这三个名字读。
     * 手拼字符串最常错逗号，这里借项目自带的 [JsonWriter]。
     */
    fun encode(points: List<StatsPoint>): String {
        return JsonWriter().arr {
            points.forEach { p ->
                itemObj {
                    put("dayMs", p.dayMs)
                    put("follower", p.follower)
                    put("guards", p.guards)
                }
            }
        }.toString()
    }

    /**
     * 解析；任何异常或顶层格式不符都返回 `emptyList()`，绝不抛。
     *
     * 容错口径（逐条写死，省得以后有人再问一遍）：
     *  - 空串 / 纯空白 / `[]` / 非法 JSON / 顶层不是数组 → 空列表。
     *  - 数组里某元素不是对象 → 丢掉该点，其余照收。
     *  - `dayMs` 缺失、不是数字、或 <= 0 → 丢掉该点（没有时间就画不到曲线上）。
     *  - `follower` / `guards` 缺失或类型不符 → **按 0**，不丢点：
     *    曲线中间塌一格比整条历史消失更好接受，下次再写一次就补回来了。
     *  - 同一个 dayMs 出现多次 → 保留最后一条；结果升序并截到最近 [MAX_DAYS] 条。
     *    所以 decode 是幂等的，被手工改乱顺序的文件读一遍就自动正过来。
     */
    fun decode(text: String): List<StatsPoint> {
        val root = try {
            MiniJson.parse(text) as? List<*>
        } catch (t: Throwable) {
            // MiniJson 对非法输入直接 error()/抛异常，这里全部吞掉
            null
        } ?: return emptyList()

        val byDay = LinkedHashMap<Long, StatsPoint>()
        for (raw in root) {
            val o = raw as? Map<*, *> ?: continue
            val day = (o["dayMs"] as? Number)?.toLong() ?: continue
            if (day <= 0L) continue
            byDay[day] = StatsPoint(
                dayMs = day,
                follower = (o["follower"] as? Number)?.toInt() ?: 0,
                guards = (o["guards"] as? Number)?.toInt() ?: 0
            )
        }
        val ordered = byDay.values.sortedBy { it.dayMs }
        return if (ordered.size > MAX_DAYS) ordered.takeLast(MAX_DAYS) else ordered
    }

    /**
     * 取最近 [days] 天（含今天），按 dayMs 升序；`days <= 0` 返回空列表。
     *
     * 窗口末端留到今天 23:59:59.999，这样调用方就算传进来一个没规整的原始时刻
     * （比如「现在还差 3 毫秒到午夜」）也不会被自己漏掉。
     * 晚于今天的点（改过系统时间、改过时区）不纳入——宁可少一段，也不让曲线里出现「明天」。
     */
    fun recent(points: List<StatsPoint>, days: Int): List<StatsPoint> {
        if (days <= 0) return emptyList()
        val today = dayStart(System.currentTimeMillis())
        // dayStart 用本地时区 Calendar，夏令时相邻两天可能是 23/25 小时；
        // 窗口下界必须同样按 Calendar 回退天数，不能用固定 86400000 乘算。
        val cal = Calendar.getInstance()
        cal.timeInMillis = today
        cal.add(Calendar.DAY_OF_YEAR, -(days - 1))
        val from = cal.timeInMillis
        cal.timeInMillis = today
        cal.add(Calendar.DAY_OF_YEAR, 1)
        cal.add(Calendar.MILLISECOND, -1)
        val to = cal.timeInMillis
        return points.filter { it.dayMs in from..to }.sortedBy { it.dayMs }
    }
}

/**
 * 按天历史的落盘位置：一个主播一个文件 `bili-stats-history-<mid>.json`。
 *
 * [dir] 由调用方给（一般是 `context.filesDir`），这里不持有 Context。
 * 读写全部包在 runCatching 里：历史数据只是「有更好」，磁盘满、目录被删、
 * 文件被别的进程写坏，都不该把统计页整页搞崩。
 */
internal class StatsHistoryStore(private val dir: File) {

    private fun fileFor(mid: Long) = File(dir, "bili-stats-history-$mid.json")

    /** 读不到就返回空列表，不区分「文件不存在」和「内容坏了」——对调用方都一样 */
    fun read(mid: Long): List<StatsPoint> = runCatching {
        val f = fileFor(mid)
        if (!f.isFile) emptyList<StatsPoint>() else StatsHistory.decode(f.readText())
    }.getOrElse { emptyList<StatsPoint>() }

    /** 写失败静默吞掉；目录不存在就先建（含多级） */
    fun write(mid: Long, points: List<StatsPoint>) {
        runCatching {
            if (!dir.isDirectory && !dir.mkdirs()) return
            // 唯一临时文件 + rename：进程被杀或并发写都不会留下半截 JSON
            val target = fileFor(mid)
            val tmp = File(dir, "${target.name}.${UUID.randomUUID()}.tmp")
            tmp.writeText(StatsHistory.encode(points))
            var ok = tmp.renameTo(target)
            if (!ok) {
                if (target.exists()) target.delete()
                ok = tmp.renameTo(target)
            }
            if (ok) {
                tmp.delete()
            } else {
                target.writeText(StatsHistory.encode(points))
                tmp.delete()
            }
        }
    }
}
