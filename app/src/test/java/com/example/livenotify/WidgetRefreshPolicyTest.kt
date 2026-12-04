package com.example.livenotify

import com.example.livenotify.monitor.WidgetRefreshPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B04 回归：删光组件后进程没退，重新添加时数据没变也必须渲染一次，
 * 否则新组件停在 initialLayout 静态态。判定逻辑抽纯函数在这里覆盖。
 */
class WidgetRefreshPolicyTest {

    @Test
    fun 删光后重新添加判定为新增() {
        // 上一次渲染过 {1,2}，中途删光（lastRenderedIds 被清成 emptySet），再添加 id=3
        assertTrue(WidgetRefreshPolicy.hasNewWidgetId(setOf(3), emptySet()))
        // 全部重新添加
        assertTrue(WidgetRefreshPolicy.hasNewWidgetId(setOf(1, 2, 3), emptySet()))
    }

    @Test
    fun 同一个组件集合不算新增() {
        assertFalse(WidgetRefreshPolicy.hasNewWidgetId(setOf(1, 2), setOf(1, 2)))
        // 删掉一个不算新增（只剩旧 id）
        assertFalse(WidgetRefreshPolicy.hasNewWidgetId(setOf(1), setOf(1, 2)))
    }

    @Test
    fun 混合集合里只要有一个新id就算新增() {
        assertTrue(WidgetRefreshPolicy.hasNewWidgetId(setOf(1, 3), setOf(1, 2)))
    }

    @Test
    fun 判重四项任一成立就渲染() {
        // 基线：都没变 → 不渲染
        assertFalse(
            WidgetRefreshPolicy.shouldRender(
                force = false, hasNewId = false, darkChanged = false, dataChanged = false
            )
        )
        assertTrue(
            WidgetRefreshPolicy.shouldRender(
                force = true, hasNewId = false, darkChanged = false, dataChanged = false
            )
        )
        // 新增 id：数据没变也要画（B04 核心）
        assertTrue(
            WidgetRefreshPolicy.shouldRender(
                force = false, hasNewId = true, darkChanged = false, dataChanged = false
            )
        )
        // 主题明暗切换
        assertTrue(
            WidgetRefreshPolicy.shouldRender(
                force = false, hasNewId = false, darkChanged = true, dataChanged = false
            )
        )
        // 数据变化
        assertTrue(
            WidgetRefreshPolicy.shouldRender(
                force = false, hasNewId = false, darkChanged = false, dataChanged = true
            )
        )
    }
}
