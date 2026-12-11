package com.mibo.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「监测新帖」判定：一条新帖只触发一次、下一条照常触发、失败退避后可重试，
 * 以及间隔范围 1..3600。旧实现榜首 id 对不上就每个间隔重复刷、事件丢了就再也不刷，
 * 这几个用例把两种失效方式都钉住。
 */
class MonitorNewPostsTest {

    @Test
    fun intervalIsCoercedToOneThrough3600() {
        assertEquals(1, coerceMonitorIntervalSeconds(0))
        assertEquals(1, coerceMonitorIntervalSeconds(-5))
        assertEquals(1, coerceMonitorIntervalSeconds(1))
        assertEquals(20, coerceMonitorIntervalSeconds(20))
        assertEquals(3600, coerceMonitorIntervalSeconds(3600))
        assertEquals(3600, coerceMonitorIntervalSeconds(7200))
    }

    @Test
    fun newPostTriggersOnceAndNextNewPostTriggersAgain() {
        val tracker = MonitorNewPostsTracker()
        val visible = listOf("10", "9", "8")

        assertTrue(tracker.shouldRefresh("11", visible, nowMillis = 0L))
        tracker.markRefreshFinished("11", success = true, nowMillis = 0L)

        // 同一条新帖（比如被过滤掉没进列表、或停在特别关注页刷的不是关注流）：
        // 不能每个间隔都重复触发。
        assertFalse(tracker.shouldRefresh("11", visible, nowMillis = 1_000L))
        assertFalse(tracker.shouldRefresh("11", visible, nowMillis = 60_000L))

        // 下一条不同的新帖照常触发，不能「用一次就失效」。
        assertTrue(tracker.shouldRefresh("12", visible, nowMillis = 61_000L))
        tracker.markRefreshFinished("12", success = true, nowMillis = 61_000L)
        assertFalse(tracker.shouldRefresh("12", visible, nowMillis = 62_000L))
        assertTrue(tracker.shouldRefresh("13", visible, nowMillis = 63_000L))
    }

    @Test
    fun postAlreadyVisibleDoesNotTrigger() {
        val tracker = MonitorNewPostsTracker()

        assertFalse(tracker.shouldRefresh("10", listOf("10", "9"), nowMillis = 0L))
        // 榜首不是列表第一条、但已经在列表里（置顶 / 插入条目把顺序打乱时）也不算新帖。
        assertFalse(tracker.shouldRefresh("9", listOf("10", "9"), nowMillis = 0L))
        assertFalse(tracker.shouldRefresh(null, listOf("10"), nowMillis = 0L))
        assertFalse(tracker.shouldRefresh("", listOf("10"), nowMillis = 0L))
    }

    @Test
    fun failedRefreshRetriesAfterCooldown() {
        val tracker = MonitorNewPostsTracker()
        val visible = listOf("10")

        assertTrue(tracker.shouldRefresh("11", visible, nowMillis = 0L))
        tracker.markRefreshFinished("11", success = false, nowMillis = 0L)

        // 冷却期内不连环重试，冷却过后同一条还能再触发，不会永久漏掉。
        assertFalse(
            tracker.shouldRefresh("11", visible, nowMillis = MONITOR_RETRY_DELAY_MILLIS - 1),
        )
        assertTrue(
            tracker.shouldRefresh("11", visible, nowMillis = MONITOR_RETRY_DELAY_MILLIS),
        )

        // 冷却只挡失败的那条，更新的帖子不受影响。
        assertTrue(tracker.shouldRefresh("12", visible, nowMillis = 1_000L))
    }
}
