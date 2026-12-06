package com.example.livenotify

import com.example.livenotify.ui.matchesMissingFilter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「只看失效」筛选谓词：开着时只放 missing 的卡片通过，关着时一张都不拦。
 * 用例数据全为虚构，只关心筛选谓词本身。
 */
class MissingFilterTest {

    @Test
    fun filterOffKeepsEverything() {
        assertTrue(matchesMissingFilter(missingOnly = false, missing = true))
        assertTrue(matchesMissingFilter(missingOnly = false, missing = false))
    }

    @Test
    fun filterOnKeepsOnlyMissing() {
        assertTrue(matchesMissingFilter(missingOnly = true, missing = true))
        assertFalse(matchesMissingFilter(missingOnly = true, missing = false))
    }

    /** 正常关注在「只看失效」下必须被挡住：这条是防误删的底线 */
    @Test
    fun normalStreamerIsHiddenWhenFilterOn() {
        val normal = false
        assertFalse(matchesMissingFilter(missingOnly = true, missing = normal))
    }
}
