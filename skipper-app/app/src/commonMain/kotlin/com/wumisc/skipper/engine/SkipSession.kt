package com.wumisc.skipper.engine

/**
 * 一次会话的状态机：窗口是谁、开了多久、点了几次、上次点到什么时候。
 * 从 Service 里抽出来，是因为它和「判定」一样重要，也必须能在靶场里被反复驱动。
 */
class SkipSession(
    private val rules: () -> List<SkipRule>,
    private val config: () -> EngineConfig,
    private val minEventGapMillis: Long = 70,
    private val idleContentGapMillis: Long = 800,
) {
    private var currentPkg: String? = null
    private var state = WindowState(openedAt = 0)
    private var lastContentEventAt = 0L

    var lastIdle: IdleReason? = null
        private set

    /**
     * 在抓取整棵无障碍树之前先问一句：这条内容事件是否已经被节流。
     * 状态变化事件不参与内容节流：开屏先来 STATE，紧接着的 CONTENT 才可能带着「跳过」节点。
     *
     * 空闲期（工作窗口已过 / 本窗已点满）判定结果必然是 Idle，不再需要 70ms 抓一次整棵树：
     * 放宽到 idleContentGapMillis（默认 800ms，仍小于学习探针 1s 的窗口缓存），
     * 长列表滚动时每条 CONTENT_CHANGED 只做一次整树映射的开销就没了。
     */
    fun canHandle(now: Long, isStateEvent: Boolean = false, pkg: String? = null): Boolean {
        if (isStateEvent) return true
        if (lastContentEventAt == 0L) return true
        // 切到新 App 是新一轮（onEvent 里会重置窗口状态），不能按旧窗口的“已点满”来降频。
        val switching = pkg != null && pkg != currentPkg
        val gap = if (!switching && isIdle(now)) idleContentGapMillis else minEventGapMillis
        return now - lastContentEventAt >= gap
    }

    private fun isIdle(now: Long): Boolean {
        val cfg = config()
        return now - state.openedAt > cfg.windowMillis || state.hits >= cfg.maxPerWindow
    }

    fun onEvent(
        pkg: String,
        activityClass: String?,
        snapshot: WindowSnapshot,
        now: Long,
        isStateEvent: Boolean = false,
    ): Verdict? {
        if (!canHandle(now, isStateEvent, pkg)) return null
        if (!isStateEvent) lastContentEventAt = now

        // 一个「窗口」= 一次进入前台，而不是一个 Activity。
        // 界面内部再怎么跳 Activity（开编辑器、进设置页），都不重置工作窗口，
        // 这样「开屏那几秒工作窗口」之外的东西永远不会被点。
        if (pkg != currentPkg) {
            currentPkg = pkg
            state = WindowState(openedAt = now)
            lastIdle = null
        }

        val verdict = SkipEngine.decide(snapshot, rules(), config(), state, now)
        if (verdict is Verdict.Idle) lastIdle = verdict.reason
        return verdict
    }

    /** 点击成功后必须调用，否则冷却和单窗上限就失效了。 */
    fun markClicked(now: Long) {
        state = state.copy(hits = state.hits + 1, lastHitAt = now)
    }

    fun state(): WindowState = state
}
