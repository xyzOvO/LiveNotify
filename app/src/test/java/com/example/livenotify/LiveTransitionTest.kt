package com.example.livenotify

import com.example.livenotify.monitor.evaluateLiveTransition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTransitionTest {

    @Test
    fun `同一场直播不重复通知`() {
        val r = evaluateLiveTransition(
            wasLive = true,
            previousStreak = 8,
            previousSessionKey = 100L,
            sessionKey = 100L,
            lastNotifiedLiveStart = 100L,
            nowLive = true,
            confirmTimes = 1
        )
        assertFalse(r.notificationCandidate)
        assertTrue(r.confirmedLive)
        assertEquals(9, r.streak)
    }

    @Test
    fun `轮询之间换场次要多确认一轮才通知`() {
        // 第一轮只累计、不给候选：平台给的开播时刻会抖动（抖音 createTime 回退、
        // 斗鱼返回上一场 start_time、B 站断流重连），一次抖动当换场会重响一遍
        val first = evaluateLiveTransition(
            wasLive = true,
            previousStreak = 6,
            previousSessionKey = 100L,
            sessionKey = 200L,
            lastNotifiedLiveStart = 100L,
            nowLive = true,
            confirmTimes = 1
        )
        assertFalse(first.notificationCandidate)
        assertFalse(first.confirmedLive)
        assertEquals(1, first.streak)

        // 第二轮：首轮未确认，isLive 仍是 false，同场次继续累计到 2 → 候选
        val second = evaluateLiveTransition(
            wasLive = false,
            previousStreak = first.streak,
            previousSessionKey = 200L,
            sessionKey = 200L,
            lastNotifiedLiveStart = 100L,
            nowLive = true,
            confirmTimes = 1
        )
        assertTrue(second.notificationCandidate)
        assertTrue(second.confirmedLive)
        assertEquals(2, second.streak)
    }

    @Test
    fun `抖动退回已通知过的场次不撤也不重响`() {
        // 平台时刻回退到「上次已经推送过的那一场」：保持确认态，引擎不会撤掉现有通知；
        // 同时 alreadyNotified 让候选为 false，不会重响
        val r = evaluateLiveTransition(
            wasLive = true,
            previousStreak = 3,
            previousSessionKey = 200L,
            sessionKey = 100L,
            lastNotifiedLiveStart = 100L,
            nowLive = true,
            confirmTimes = 1
        )
        assertTrue(r.confirmedLive)
        assertFalse(r.notificationCandidate)
        assertEquals(1, r.streak)
    }

    @Test
    fun `从未在播到在播仍按原阈值一次确认`() {
        // 对照：首次开播不受「换场至少两轮」影响，confirmTimes = 1 时首轮即候选
        val r = evaluateLiveTransition(
            wasLive = false,
            previousStreak = 0,
            previousSessionKey = 0L,
            sessionKey = 500L,
            lastNotifiedLiveStart = 0L,
            nowLive = true,
            confirmTimes = 1
        )
        assertTrue(r.notificationCandidate)
        assertTrue(r.confirmedLive)
        assertEquals(1, r.streak)
    }

    @Test
    fun `新场次需要重新连续确认`() {
        val first = evaluateLiveTransition(
            wasLive = true,
            previousStreak = 6,
            previousSessionKey = 100L,
            sessionKey = 200L,
            lastNotifiedLiveStart = 100L,
            nowLive = true,
            confirmTimes = 2
        )
        assertFalse(first.notificationCandidate)
        assertFalse(first.confirmedLive)
        assertEquals(1, first.streak)

        val second = evaluateLiveTransition(
            wasLive = false,
            previousStreak = first.streak,
            previousSessionKey = 200L,
            sessionKey = 200L,
            lastNotifiedLiveStart = 100L,
            nowLive = true,
            confirmTimes = 2
        )
        assertTrue(second.notificationCandidate)
        assertTrue(second.confirmedLive)
        assertEquals(2, second.streak)
    }

    @Test
    fun `未达到确认次数时下一轮继续累计`() {
        val first = evaluateLiveTransition(
            wasLive = false,
            previousStreak = 0,
            previousSessionKey = 0L,
            sessionKey = 300L,
            lastNotifiedLiveStart = 0L,
            nowLive = true,
            confirmTimes = 3
        )
        assertFalse(first.confirmedLive)
        assertEquals(1, first.streak)

        val second = evaluateLiveTransition(
            wasLive = false,
            previousStreak = first.streak,
            previousSessionKey = 300L,
            sessionKey = 300L,
            lastNotifiedLiveStart = 0L,
            nowLive = true,
            confirmTimes = 3
        )
        assertEquals(2, second.streak)
        assertFalse(second.notificationCandidate)
    }

    @Test
    fun `下播后重新开播会重置确认次数`() {
        val offline = evaluateLiveTransition(
            wasLive = true,
            previousStreak = 4,
            previousSessionKey = 100L,
            sessionKey = 0L,
            lastNotifiedLiveStart = 100L,
            nowLive = false,
            confirmTimes = 2
        )
        assertEquals(0, offline.streak)
        assertFalse(offline.confirmedLive)

        val next = evaluateLiveTransition(
            wasLive = false,
            previousStreak = offline.streak,
            previousSessionKey = 0L,
            sessionKey = 400L,
            lastNotifiedLiveStart = 100L,
            nowLive = true,
            confirmTimes = 2
        )
        assertEquals(1, next.streak)
        assertFalse(next.notificationCandidate)
    }

    @Test
    fun `无场次时间的平台仍按开播跳变通知`() {
        val r = evaluateLiveTransition(
            wasLive = false,
            previousStreak = 0,
            previousSessionKey = 0L,
            sessionKey = 0L,
            lastNotifiedLiveStart = 0L,
            nowLive = true,
            confirmTimes = 1
        )
        assertTrue(r.notificationCandidate)
        assertTrue(r.confirmedLive)
    }
}
