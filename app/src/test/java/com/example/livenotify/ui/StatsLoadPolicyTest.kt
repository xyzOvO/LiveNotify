package com.example.livenotify.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * load() 去重策略的纯函数回归测试（无 android.jar 依赖）。
 *
 * 覆盖 B09：UidDialog.onConfirm 直接 load + selectedUid 变触发 LaunchedEffect
 * 再 load 一次，第一次 load 置 loading=true 后第二次到达原早退条件不成立，
 * 两个协程各发一轮请求。shouldSkipLoad 在「同 uid 正在加载」时也必须跳过。
 */
class StatsLoadPolicyTest {

    @Test
    fun forceNeverSkips() {
        assertFalse(shouldSkipLoad(true, 42L, true, true, 42L))
        assertFalse(shouldSkipLoad(true, 42L, false, false, 42L))
    }

    @Test
    fun differentUidNeverSkips() {
        assertFalse(shouldSkipLoad(false, 42L, true, true, 43L))
        assertFalse(shouldSkipLoad(false, 42L, false, false, 43L))
    }

    @Test
    fun sameUidLoadingSkips() {
        // B09 核心：第一次 load 已经置 loading=true，第二次重复调用要去重
        assertTrue(shouldSkipLoad(false, 42L, true, false, 42L))
        assertTrue(shouldSkipLoad(false, 42L, true, true, 42L))
    }

    @Test
    fun sameUidWithDataSkips() {
        // 老逻辑：已有数据且未加载 → 跳过
        assertTrue(shouldSkipLoad(false, 42L, false, true, 42L))
    }

    @Test
    fun sameUidFreshLoads() {
        // 同 uid 但无数据、未在加载 → 正常加载
        assertFalse(shouldSkipLoad(false, 42L, false, false, 42L))
    }
}
