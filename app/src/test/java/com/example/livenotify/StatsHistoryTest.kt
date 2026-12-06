package com.example.livenotify

import com.example.livenotify.bili.StatsHistory
import com.example.livenotify.bili.StatsHistoryStore
import com.example.livenotify.bili.StatsPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar

/**
 * 按天历史是「官方接口取当前值 + 本机自己攒曲线」的唯一数据来源。
 * 一旦哪天算错或者读崩，用户看到的就是一条断掉或乱序的粉丝曲线，
 * 比没有曲线更让人误会，所以这些边界都得有测试盯着。
 *
 * 全部是纯 JVM 用例，不碰 Context / Android。
 */
class StatsHistoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val dayMs = 86_400_000L

    /** 用默认时区构造一个具体时刻，避免测试里写死某个时区的绝对毫秒 */
    private fun tsOf(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
        val c = Calendar.getInstance()
        c.clear()
        c.set(year, month - 1, day, hour, minute, 0)
        return c.timeInMillis
    }

    /** 从某天 00:00 起加减整天；用 Calendar 做，夏令时地区也不会偏一小时 */
    private fun dayOffset(base: Long, days: Int): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = base
        c.add(Calendar.DAY_OF_YEAR, days)
        return StatsHistory.dayStart(c.timeInMillis)
    }

    // ── dayStart ────────────────────────────────────────────────────────

    @Test
    fun `dayStart 把同一天的不同时刻规整到同一个零点`() {
        val morning = tsOf(2024, 5, 17, 6, 30)
        val noon = tsOf(2024, 5, 17, 12, 0)
        val night = tsOf(2024, 5, 17, 23, 59)

        val base = StatsHistory.dayStart(noon)
        assertEquals(base, StatsHistory.dayStart(morning))
        assertEquals(base, StatsHistory.dayStart(night))
        // 幂等：已经是零点再规整一次不变，否则调用方重复调用会漂
        assertEquals(base, StatsHistory.dayStart(base))
        // 规整结果本身必须正好是当天 0 点：毫秒字段被清零
        assertEquals(0L, base % 1000)
    }

    @Test
    fun `dayStart 相邻两天相差一天`() {
        val first = tsOf(2024, 5, 17, 13, 0)
        val next = dayOffset(first, 1)
        val delta = next - StatsHistory.dayStart(first)

        // 非夏令时地区正好 86400000；切换日就是 23 / 25 小时，两种都算对
        assertTrue(
            "相邻两天差值异常：$delta",
            delta == dayMs || delta == dayMs - 3_600_000L || delta == dayMs + 3_600_000L
        )
        // 反过来也必须一致：时间戳 +1 天仍然落在「第二天」
        assertEquals(next, StatsHistory.dayStart(first + dayMs + 3_600_000L))
        assertFalse(next == StatsHistory.dayStart(first))
    }

    // ── upsert ──────────────────────────────────────────────────────────

    @Test
    fun `upsert 新增后按 dayMs 升序`() {
        val d0 = StatsHistory.dayStart(tsOf(2024, 5, 17, 9, 0))
        val d1 = dayOffset(d0, 1)
        val d2 = dayOffset(d0, 2)

        // 入参故意乱序，验证输出被排好
        var list = emptyList<StatsPoint>()
        list = StatsHistory.upsert(list, StatsPoint(d2, 1300, 60))
        list = StatsHistory.upsert(list, StatsPoint(d0, 1200, 50))
        list = StatsHistory.upsert(list, StatsPoint(d1, 1250, 55))

        assertEquals(listOf(d0, d1, d2), list.map { it.dayMs })
        assertEquals(1300, list.last().follower)
        assertEquals(3, list.size)
    }

    @Test
    fun `upsert 同一天覆盖旧值且长度不变`() {
        val d0 = StatsHistory.dayStart(tsOf(2024, 5, 17, 9, 0))
        val d1 = dayOffset(d0, 1)
        val before = listOf(StatsPoint(d0, 1200, 50), StatsPoint(d1, 1250, 55))

        val after = StatsHistory.upsert(before, StatsPoint(d1, 1266, 57))

        assertEquals(before.size, after.size)
        assertEquals(StatsPoint(d1, 1266, 57), after.last())
        // 覆盖不能把前一天的挤掉
        assertEquals(StatsPoint(d0, 1200, 50), after.first())
    }

    @Test
    fun `upsert 超过 MAX_DAYS 时丢掉最旧的一天`() {
        val base = StatsHistory.dayStart(tsOf(2020, 1, 1, 12, 0))
        // 先塞满 MAX_DAYS 天（0..MAX_DAYS-1）
        val full = (0 until StatsHistory.MAX_DAYS).map { i ->
            StatsPoint(dayOffset(base, i), 1000 + i, i % 100)
        }
        assertEquals(StatsHistory.MAX_DAYS, full.size)

        val newest = dayOffset(base, StatsHistory.MAX_DAYS)
        val grown = StatsHistory.upsert(full, StatsPoint(newest, 9999, 88))

        assertEquals(StatsHistory.MAX_DAYS, grown.size)
        assertEquals("最旧的一天应被丢掉", dayOffset(base, 1), grown.first().dayMs)
        assertEquals(newest, grown.last().dayMs)
        assertEquals(9999, grown.last().follower)
        // 已经在窗口内的旧点不该触发截断
        val touched = StatsHistory.upsert(grown, StatsPoint(dayOffset(base, 5), 4242, 42))
        assertEquals(StatsHistory.MAX_DAYS, touched.size)
        assertEquals(4242, touched.first { it.dayMs == dayOffset(base, 5) }.follower)
    }

    // ── encode / decode ─────────────────────────────────────────────────

    @Test
    fun `encode 与 decode 完整往返`() {
        val d0 = StatsHistory.dayStart(tsOf(2024, 5, 17, 9, 0))
        val d1 = dayOffset(d0, 1)
        val points = listOf(
            StatsPoint(d0, 1234, 56),
            StatsPoint(d1, 1236, 0)
        )

        val text = StatsHistory.encode(points)
        assertEquals(points, StatsHistory.decode(text))
        // 契约要求的单行、固定字段名
        assertTrue(text.startsWith("[{"))
        assertTrue(text.endsWith("}]"))
        assertFalse("必须是单行", text.contains("\n"))
        assertTrue(text.contains("\"dayMs\":$d0"))
        assertTrue(text.contains("\"follower\":1234"))
        assertTrue(text.contains("\"guards\":56"))
        // 空列表也该是合法 JSON，且读回来是空
        assertEquals("[]", StatsHistory.encode(emptyList()))
        assertEquals(emptyList<StatsPoint>(), StatsHistory.decode("[]"))
    }

    @Test
    fun `decode 空串 空数组 垃圾文本都返回空列表`() {
        assertEquals(emptyList<StatsPoint>(), StatsHistory.decode(""))
        assertEquals(emptyList<StatsPoint>(), StatsHistory.decode("   \n\t "))
        assertEquals(emptyList<StatsPoint>(), StatsHistory.decode("[]"))
        assertEquals(emptyList<StatsPoint>(), StatsHistory.decode("[ ]"))
        assertEquals(emptyList<StatsPoint>(), StatsHistory.decode("not json"))
        assertEquals(emptyList<StatsPoint>(), StatsHistory.decode("{\"dayMs\":1}")) // 顶层不是数组
        assertEquals(emptyList<StatsPoint>(), StatsHistory.decode("[{\"dayMs\":1}] trailing"))
        assertEquals(emptyList<StatsPoint>(), StatsHistory.decode("["))
    }

    @Test
    fun `decode 字段缺失或类型错误不抛异常`() {
        val text = """
            [
              {"dayMs": 1735660800000},
              {"dayMs": "1735660800000", "follower": 1, "guards": 2},
              {"follower": 5, "guards": 7},
              {"dayMs": -1, "follower": 5, "guards": 7},
              {"dayMs": 1735747200000, "follower": "abc", "guards": true},
              [1, 2, 3],
              null,
              "oops"
            ]
        """.trimIndent()

        val got = StatsHistory.decode(text)
        // 只有两条能定位到时间；数量字段类型不对按 0 处理，点本身保留
        assertEquals(2, got.size)
        assertEquals(StatsPoint(1735660800000L, 0, 0), got[0])
        assertEquals(StatsPoint(1735747200000L, 0, 0), got[1])
    }

    @Test
    fun `decode 对重复天去重并升序`() {
        val text = """
            [
              {"dayMs": 300, "follower": 3, "guards": 0},
              {"dayMs": 100, "follower": 1, "guards": 0},
              {"dayMs": 200, "follower": 2, "guards": 0},
              {"dayMs": 200, "follower": 22, "guards": 5}
            ]
        """.trimIndent()

        val got = StatsHistory.decode(text)
        assertEquals(listOf(100L, 200L, 300L), got.map { it.dayMs })
        // 同一天保留最后一条
        assertEquals(StatsPoint(200L, 22, 5), got[1])
    }

    // ── recent ──────────────────────────────────────────────────────────

    @Test
    fun `recent 的边界天数`() {
        val today = StatsHistory.dayStart(System.currentTimeMillis())
        val points = listOf(
            StatsPoint(dayOffset(today, -3), 900, 9),
            StatsPoint(dayOffset(today, -2), 910, 9),
            StatsPoint(dayOffset(today, -1), 920, 9),
            StatsPoint(today, 930, 9)
        )

        assertEquals(emptyList<StatsPoint>(), StatsHistory.recent(points, 0))
        assertEquals(emptyList<StatsPoint>(), StatsHistory.recent(points, -5))

        // 正好等于已有天数：全都要
        assertEquals(4, StatsHistory.recent(points, 4).size)
        // 大于已有天数：不报错，全给，仍然升序
        val wide = StatsHistory.recent(points, 999)
        assertEquals(points, wide)
        // 只要最近一天：只剩今天
        assertEquals(listOf(today), StatsHistory.recent(points, 1).map { it.dayMs })
        // 最近两天：今天 + 昨天
        assertEquals(listOf(dayOffset(today, -1), today), StatsHistory.recent(points, 2).map { it.dayMs })
        // 没传满窗口，不能凭空补点
        assertEquals(3, StatsHistory.recent(points.drop(1), 30).size)
    }

    // ── StatsHistoryStore ───────────────────────────────────────────────

    @Test
    fun `store 写入后能原样读回`() {
        val store = StatsHistoryStore(tmp.root)
        val d0 = StatsHistory.dayStart(tsOf(2024, 5, 17, 9, 0))
        val points = listOf(StatsPoint(d0, 1234, 56), StatsPoint(dayOffset(d0, 1), 1240, 58))

        store.write(10001L, points)
        assertEquals(points, store.read(10001L))
        assertTrue(File(tmp.root, "bili-stats-history-10001.json").isFile)
        // 不同 mid 互相隔离
        assertEquals(emptyList<StatsPoint>(), store.read(10002L))
    }

    @Test
    fun `store 目录不存在时自动建目录 坏文件读成空列表`() {
        val nested = File(tmp.root, "stats/history")
        val store = StatsHistoryStore(nested)
        val points = listOf(StatsPoint(StatsHistory.dayStart(tsOf(2024, 5, 17, 9, 0)), 1, 2))

        store.write(10001L, points)
        assertEquals(points, store.read(10001L))

        // 内容坏了只影响这一份，读取不抛异常
        File(nested, "bili-stats-history-10002.json").writeText("{ 坏的")
        assertEquals(emptyList<StatsPoint>(), store.read(10002L))
    }
}
