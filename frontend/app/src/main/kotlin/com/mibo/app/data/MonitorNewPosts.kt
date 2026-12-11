package com.mibo.app.data

/** 「监测新帖」的检测间隔下限（秒）。 */
const val MONITOR_INTERVAL_MIN_SECONDS = 1

/** 「监测新帖」的检测间隔上限（秒）。 */
const val MONITOR_INTERVAL_MAX_SECONDS = 3600

/** 刷新失败后，同一条新帖至少隔这么久才重试，避免间隔设为 1 秒时连环撞接口。 */
const val MONITOR_RETRY_DELAY_MILLIS = 15_000L

/** 把用户填的监测间隔收进 [MONITOR_INTERVAL_MIN_SECONDS]..[MONITOR_INTERVAL_MAX_SECONDS]。 */
fun coerceMonitorIntervalSeconds(value: Int): Int =
    value.coerceIn(MONITOR_INTERVAL_MIN_SECONDS, MONITOR_INTERVAL_MAX_SECONDS)

/**
 * 「监测新帖」的一次性判定状态机。
 *
 * 旧实现只拿服务端榜首 id 与当前列表榜首 id 比：只要榜首那条被关键词 / 拉黑 / 陈旧条目
 * 过滤掉，或用户停在特别关注页（刷新的不是关注流本身），两个 id 就永远对不上，于是每个
 * 间隔都重复触发一次刷新，连环请求很容易把接口撞进风控，之后看起来就像功能失效了。
 * 反过来，触发事件走 SharedFlow 时又可能因为没有收集者、缓冲满、或回顶滚动被手势打断
 * 而丢失 / 让收集协程退出，同样表现为「用一次就失效」。
 *
 * 这里把判定收成纯逻辑：一条新帖只触发一次，触发后记下它的 id；下一条不同的新帖照常
 * 触发。刷新失败时不记为已处理，但同一条至少隔 [MONITOR_RETRY_DELAY_MILLIS] 才重试，
 * 免得 1 秒间隔下失败连环重试。
 */
class MonitorNewPostsTracker {

    /** 已经成功触发过刷新的最新一条 id；再见到它不再重复触发。 */
    private var handledNewestId: String? = null

    /** 上次刷新失败的那条 id，以及它最早可重试的时刻。 */
    private var failedNewestId: String? = null
    private var retryAfterMillis: Long = 0L

    /**
     * 服务端关注流榜首是 [newestId]、当前列表里能看到 [visibleIds] 时，是否该触发刷新。
     * [nowMillis] 由调用方传入，方便测试里用假时钟。
     */
    fun shouldRefresh(newestId: String?, visibleIds: Collection<String>, nowMillis: Long): Boolean {
        if (newestId.isNullOrBlank()) return false
        if (newestId in visibleIds) {
            // 已经在列表里了：清掉旧记录，免得这条被删 / 刷走后又被误判成新帖反复触发。
            if (handledNewestId == newestId) handledNewestId = null
            if (failedNewestId == newestId) {
                failedNewestId = null
                retryAfterMillis = 0L
            }
            return false
        }
        if (newestId == handledNewestId) return false
        if (newestId == failedNewestId && nowMillis < retryAfterMillis) return false
        return true
    }

    /** 一次触发的刷新收尾后回报结果：成功记为已处理，失败进入重试冷却。 */
    fun markRefreshFinished(newestId: String, success: Boolean, nowMillis: Long) {
        if (success) {
            handledNewestId = newestId
            failedNewestId = null
            retryAfterMillis = 0L
        } else {
            failedNewestId = newestId
            retryAfterMillis = nowMillis + MONITOR_RETRY_DELAY_MILLIS
        }
    }
}
