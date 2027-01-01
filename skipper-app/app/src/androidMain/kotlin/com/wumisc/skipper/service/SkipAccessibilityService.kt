package com.wumisc.skipper.service

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import com.wumisc.skipper.data.SkipHit
import com.wumisc.skipper.data.Settings
import com.wumisc.skipper.engine.EngineConfig
import com.wumisc.skipper.engine.SkipSession
import com.wumisc.skipper.engine.Verdict
import com.wumisc.skipper.graph
import com.wumisc.skipper.platform.AndroidSnapshot
import com.wumisc.skipper.platform.SnapshotMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 平台层：只负责三件事——取快照、执行点击、上报。
 * 「该不该点、同一窗口点几次」全在 SkipSession / SkipEngine 里，那边有靶场盯着。
 */
class SkipAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val heartbeat = Handler(Looper.getMainLooper())
    private var settings = Settings()
    private var cachedSettings: Settings? = null
    private var cachedConfig = EngineConfig()
    private var screenW = 0
    private var screenH = 0
    /** 系统里已启用的输入法包名；输入法窗口一律不碰。 */
    private var imePackages: Set<String> = emptySet()
    private var imeWindowCheckedAt = 0L
    private var imeWindowVisible = false
    private var vibrator: android.os.Vibrator? = null
    private val windowManager by lazy { getSystemService(WindowManager::class.java) }

    private val session by lazy {
        SkipSession(
            rules = { graph.rules.activeRules(settings) },
            config = { config() },
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        graph.settings.setConnected(true)
        graph.stats.setConnected(true)
        dbg { "服务已连接" }
        updateScreenSize()
        refreshImePackages()
        scope.launch {
            graph.settings.state.collect {
                settings = it
                cachedSettings = null
                dbg { "设置更新 enabled=${it.enabled} 窗口=${it.windowMillis}ms 冷却=${it.cooldownMillis}ms 上限=${it.maxPerWindow}" }
            }
        }
        heartbeat.post(heartbeatTask)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        dbg { "服务断开" }
        graph.settings.setConnected(false)
        graph.stats.setConnected(false)
        heartbeat.removeCallbacksAndMessages(null)
        scope.cancel()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 旋转/分屏/折叠后重新取一次窗口边界；不需要每条事件都问 WindowManager。
        updateScreenSize()
        refreshImePackages()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
      try {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return

        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isBlank()) return
        // 自己的界面（设置页/首页/列表滚动会产生大量内容事件）不跳过也不学习：
        // 直接返回，省掉每次输入/滚动一次的整树映射与规则比对。
        if (pkg == packageName) return
        val eventType = event.eventType
        val isStateEvent = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        // 输入法正在显示：整窗静默，不抓树、不学习、不点击。
        // Flutter / WebView 的输入框在无障碍树被反复读取时容易丢焦点，输入法会被顶回去。
        if (isImeScene(pkg, isStateEvent)) return
        val activityClass = event.className?.toString()

        // 学习只在窗口状态事件上跑；跳过总开关关闭不影响学习探针。
        if (!settings.enabled && !isStateEvent) return
        val diag = graph.learn.diagEnabled()
        if (diag) graph.stats.onEvent(eventType, pkg, activityClass, 0)

        val root = rootInActiveWindow ?: activeRoot()
        if (root == null) {
            if (diag) graph.stats.onRootNull(pkg, activityClass)
            graph.learn.onWindow(pkg, emptyList(), isStateEvent)
            dbg { "根节点为空 pkg=$pkg" }
            return
        }
        val now = SystemClock.uptimeMillis()
        if (settings.enabled && !session.canHandle(now, isStateEvent, pkg)) {
            if (diag) graph.stats.onThrottle(pkg)
            dbg { "  节流：内容事件间隔未到（工作期 70ms / 空闲期 800ms），丢弃（不抓树）" }
            return
        }
        ensureScreenSize()
        val snapshot = SnapshotMapper.map(pkg, activityClass, root, screenW, screenH)
        if (diag) graph.stats.onNodes(snapshot.window.nodes.size)
        dbg { "事件 pkg=$pkg cls=${event.className} 节点=${snapshot.window.nodes.size} 屏=${screenW}x$screenH" }

        graph.learn.onWindow(pkg, snapshot.window.nodes, isStateEvent)
        if (!settings.enabled) return

        when (val verdict = session.onEvent(pkg, activityClass, snapshot.window, now, isStateEvent)) {
            null -> {
                if (diag) graph.stats.onThrottle(pkg)
                dbg { "  节流：两条事件间隔 <70ms，丢弃" }
            }
            is Verdict.Skip -> {
                if (diag) graph.stats.onVerdict("命中：${verdict.rule.title}", verdict.score, verdict.rule.id)
                dbg { "  命中 label=\"${verdict.node.label}\" 分数=${fmt(verdict.score)} 规则=${verdict.rule.id} 区域=${verdict.node.bounds}" }
                performSkip(verdict, snapshot, now)
            }
            is Verdict.Idle -> {
                if (diag) graph.stats.onVerdict(reasonText(verdict.reason), verdict.best, verdict.ruleId)
                dbg { "  未命中 原因=${reasonText(verdict.reason)} 最高分=${fmt(verdict.best)} 规则=${verdict.ruleId ?: "-"}" }
                if (verdict.reason == com.wumisc.skipper.engine.IdleReason.NO_NODE ||
                    verdict.reason == com.wumisc.skipper.engine.IdleReason.LOW_SCORE
                ) {
                    val suspect = com.wumisc.skipper.engine.Advisor.suspect(
                        snapshot.window, session.state(), config(), now,
                    )
                    if (suspect != null) {
                        graph.suggest.record(
                            com.wumisc.skipper.data.Suggestion(
                                pkg = suspect.pkg,
                                label = suspect.label,
                                viewId = suspect.viewId,
                                activity = suspect.activity,
                                score = suspect.score,
                                lastAt = System.currentTimeMillis(),
                            )
                        )
                        dbg { "  侦察：像跳过但没规则 label=\"${suspect.label}\" pkg=${suspect.pkg}" }
                    }
                }
            }
        }
      } catch (e: Exception) {
        // 无障碍服务里任何一条坏节点/ROM 异常都不能把整个服务带崩。
        dbg { "事件处理异常：${e.message}" }
      }
    }

    /** 有些 ROM 上 rootInActiveWindow 为 null，退一步从 windows 里找活动的那个。 */
    private fun activeRoot(): AccessibilityNodeInfo? = runCatching {
        val ws = windows
        (ws.firstOrNull { it.isActive } ?: ws.firstOrNull())?.root
    }.getOrNull()

    private fun refreshImePackages() {
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        imePackages = runCatching { imm.enabledInputMethodList.map { it.packageName }.toSet() }
            .getOrDefault(emptySet())
    }

    /**
     * 当前是否处于输入状态：
     * 1. 事件来自输入法包名；
     * 2. 窗口列表里存在 TYPE_INPUT_METHOD 的窗口（键盘已弹出）。
     * 两种情况都不该有任何点击与抓树行为。
     *
     * windows 是跨进程查询，每条内容事件都问一次太贵：结果缓存 IME_RECHECK_MS，
     * 输入法相关状态事件（弹出/收起都会发 STATE）强制重查，保证切换跟手。
     */
    private fun isImeScene(pkg: String, stateEvent: Boolean): Boolean {
        if (pkg in imePackages) return true
        val now = SystemClock.uptimeMillis()
        if (!stateEvent && now - imeWindowCheckedAt < IME_RECHECK_MS) return imeWindowVisible
        imeWindowVisible = runCatching { windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }
            .getOrDefault(false)
        imeWindowCheckedAt = now
        return imeWindowVisible
    }

    private fun reasonText(reason: com.wumisc.skipper.engine.IdleReason): String = when (reason) {
        com.wumisc.skipper.engine.IdleReason.BLOCKED_PACKAGE -> "包名在黑名单里（金融/支付/政务/系统）"
        com.wumisc.skipper.engine.IdleReason.FOCUSED_INPUT -> "输入框正在输入，整窗暂停"
        com.wumisc.skipper.engine.IdleReason.WINDOW_EXPIRED -> "超过工作窗口，本界面不再动作"
        com.wumisc.skipper.engine.IdleReason.WINDOW_LIMIT -> "本界面已点满次数"
        com.wumisc.skipper.engine.IdleReason.COOLDOWN -> "冷却中"
        com.wumisc.skipper.engine.IdleReason.NO_NODE -> "没有候选（文字/位置/尺寸/可点性任一不满足）"
        com.wumisc.skipper.engine.IdleReason.LOW_SCORE -> "有候选但分数不够"
    }

    private fun fmt(value: Float): String = String.format(java.util.Locale.US, "%.2f", value)

    private inline fun dbg(message: () -> String) {
        if (settings.debugLog) graph.debug.append(message())
    }

    private fun performSkip(verdict: Verdict.Skip, snapshot: AndroidSnapshot, now: Long) {
        val node = snapshot.node(verdict.node.id) ?: return
        if (!click(node)) return

        session.markClicked(now)
        graph.hits.record(
            SkipHit(
                at = System.currentTimeMillis(),
                pkg = snapshot.window.pkg,
                ruleId = verdict.rule.id,
                text = verdict.node.label,
                score = verdict.score,
            ),
            keepHistory = settings.keepHistory,
        )
        if (settings.vibrateOnSkip) vibrate()
    }

    /** 点得动就点；点不动就沿父链找第一个可点的，最多四层。 */
    private fun click(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        var parent = node.parent
        var depth = 0
        while (parent != null && depth < 4) {
            if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            parent = parent.parent
            depth++
        }
        return false
    }

    private fun vibrate() {
        runCatching {
            // 震动器查一次缓存住，不用每次跳过都跨进程问一遍 VibratorManager。
            var v = vibrator
            if (v == null) {
                v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator
                }
                vibrator = v
            }
            v?.vibrate(android.os.VibrationEffect.createOneShot(14, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun config(): EngineConfig {
        val current = settings
        cachedSettings?.let { if (it == current) return cachedConfig }
        cachedConfig = EngineConfig(
            windowMillis = current.windowMillis,
            cooldownMillis = current.cooldownMillis,
            maxPerWindow = current.maxPerWindow,
            deniedPackages = current.denyPackages.split(',').map { it.trim() }.filter { it.isNotEmpty() },
        )
        cachedSettings = current
        return cachedConfig
    }

    private fun updateScreenSize() {
        val wm = windowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.currentWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                screenW = bounds.width()
                screenH = bounds.height()
                return
            }
        }
        val dm = resources.displayMetrics
        screenW = dm.widthPixels
        screenH = dm.heightPixels
    }

    private fun ensureScreenSize() {
        if (screenW <= 0 || screenH <= 0) updateScreenSize()
    }

    private val heartbeatTask = object : Runnable {
        override fun run() {
            graph.settings.markAlive(System.currentTimeMillis())
            heartbeat.postDelayed(this, HEARTBEAT_MS)
        }
    }

    private companion object {
        const val HEARTBEAT_MS = 10_000L
        const val IME_RECHECK_MS = 400L
    }
}
