package com.wumisc.skipper.engine

/**
 * 引擎是纯函数：给一帧窗口快照 + 规则 + 窗口状态，回答「点不点，点哪个」。
 * 它不持有 Android 对象，也不自己做点击——点不点由它决定，怎么点交给平台层。
 */
object SkipEngine {

    fun decide(
        window: WindowSnapshot,
        rules: List<SkipRule>,
        config: EngineConfig,
        state: WindowState,
        now: Long,
    ): Verdict {
        if (Safety.isBlocked(window.pkg)) return Verdict.Idle(IdleReason.BLOCKED_PACKAGE)
        if (Safety.isDenied(window.pkg, config.deniedPackages)) return Verdict.Idle(IdleReason.BLOCKED_PACKAGE)
        if (window.nodes.isEmpty()) return Verdict.Idle(IdleReason.NO_NODE)
        // 有输入框正在接收输入时整窗静默：任何点击都会抢走焦点、把输入法顶掉。
        if (window.nodes.any { it.focused && it.editable }) return Verdict.Idle(IdleReason.FOCUSED_INPUT)

        if (now - state.openedAt > config.windowMillis) {
            return Verdict.Idle(IdleReason.WINDOW_EXPIRED)
        }
        if (state.hits >= config.maxPerWindow) {
            return Verdict.Idle(IdleReason.WINDOW_LIMIT)
        }
        if (state.hits > 0 && now - state.lastHitAt < config.cooldownMillis) {
            return Verdict.Idle(IdleReason.COOLDOWN)
        }

        // 热路径：不再每帧 filter 出新的规则列表，直接遍历并跳过不适用项，零分配。
        var hasApplicable = false
        for (rule in rules) {
            if (rule.enabled && rule.matchesPackage(window.pkg)) { hasApplicable = true; break }
        }
        if (!hasApplicable) return Verdict.Idle(IdleReason.NO_NODE)

        var best: Verdict.Skip? = null
        var bestScore = 0f
        var bestRule: String? = null
        // 不可点、无尺寸的节点无论哪条规则都不可能命中，先筛掉再清洗文字。
        val features = ArrayList<NodeFeatures>(window.nodes.size)
        for (node in window.nodes) {
            if ((!node.clickable && !node.clickableAncestor) || node.bounds.width <= 0 || node.bounds.height <= 0) continue
            features += NodeFeatures(node)
        }

        for (rule in rules) {
            if (!rule.enabled || !rule.matchesPackage(window.pkg)) continue
            for (f in features) {
                val score = Scoring.score(f, rule, window)
                if (score <= 0f) continue
                if (score > bestScore || (score == bestScore && best != null && f.node.bounds.area < best.node.bounds.area)) {
                    bestScore = score
                    bestRule = rule.id
                    best = Verdict.Skip(f.node, rule, score)
                }
            }
        }

        return when {
            best == null -> Verdict.Idle(IdleReason.NO_NODE)
            bestScore < config.minScore -> Verdict.Idle(IdleReason.LOW_SCORE, bestScore, bestRule)
            else -> best
        }
    }
}
