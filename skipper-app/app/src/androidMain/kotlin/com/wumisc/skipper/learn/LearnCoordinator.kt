package com.wumisc.skipper.learn

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.FileObserver
import com.wumisc.skipper.data.LearnStore
import com.wumisc.skipper.engine.UiNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * L0/L1 的唯一入口。
 *
 * 约束：
 * - 只在 TYPE_WINDOW_STATE_CHANGED 跑 L0；内容事件不参与学习。
 * - L1 每个包每个版本只查一次清单，IO 线程跑，不阻塞跳过引擎。
 * - 不读 dex、不枚举全部包、不申请 QUERY_ALL_PACKAGES、不申请 INTERNET。
 */
class LearnCoordinator(
    private val context: Context,
    private val store: LearnStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = File(context.filesDir, "learn").apply { mkdirs() }
    private val checked = HashSet<String>()
    private val windows = ConcurrentHashMap<String, CachedWindow>()
    private val versionCodes = ConcurrentHashMap<String, Long>()
    @Volatile
    private var lastExternalPkg = ""
    private var observer: FileObserver? = null
    private var heartbeatJob: Job? = null
    private var lastWindowCacheAt = 0L

    data class CachedWindow(val nodes: List<UiNode>, val at: Long)

    val state = store.state
    val catalog: SdkCatalog = store.catalog()

    fun learnEnabled(): Boolean = store.learnEnabled()

    fun diagEnabled(): Boolean = store.diagEnabled()

    fun start() {
        if (observer != null) return
        observe()
        handlePendingRequest()
        // LearnStore.init 已在 IO 线程加载磁盘状态；这里不再重复 refresh 一次全量读盘。
        heartbeatJob = scope.launch {
            while (isActive) {
                store.heartbeat()
                // 屏幕熄灭后没必要 15 秒写一次状态；60 秒仍能让模块判定 App 在线。
                delay(if (isInteractive()) HEARTBEAT_MS else HEARTBEAT_SCREEN_OFF_MS)
            }
        }
    }

    fun stop() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        observer?.stopWatching()
        observer = null
    }

    /**
     * AccessibilityService 每次拿到快照后调用。
     * 即使跳过总开关关闭，学习探针仍可工作；两者互不绑定。
     */
    fun onWindow(pkg: String, nodes: List<UiNode>, isStateEvent: Boolean) {
        if (pkg.isBlank() || pkg == context.packageName) return
        if (!store.learnEnabled()) return
        val previousPkg = lastExternalPkg
        lastExternalPkg = pkg
        store.setCurrentPackage(pkg)
        // 内容事件可能每秒几十条；节点缓存最多 1 秒更新一次，避免复制整棵树。
        // 切到新 App 时立刻更新，避免学习页读到上一个 App 的旧窗口。
        val now = System.currentTimeMillis()
        if (isStateEvent || pkg != previousPkg || now - lastWindowCacheAt >= WINDOW_CACHE_MS) {
            windows[pkg] = CachedWindow(nodes, now)
            lastWindowCacheAt = now
            trimWindows()
        }

        if (!isStateEvent) return
        if (!store.config().probe) return

        val hits = matchUi(nodes)
        if (hits.isNotEmpty()) {
            store.record(pkg, versionCode(pkg), hits, "ui")
            return
        }

        // L0 没认出来，才查一次清单；同一包同一版本只查一次。
        val vc = versionCode(pkg)
        val key = pkg + "#" + vc
        if (checked.add(key)) {
            scope.launch {
                val manifestHits = manifestHits(pkg)
                if (manifestHits.isNotEmpty()) {
                    store.record(pkg, vc, manifestHits, "manifest")
                } else {
                    store.enqueue(pkg, vc)
                }
            }
        }
    }

    /**
     * WebUI 的「学习当前 App」最终落到这里。
     * pkg 为空时用最后一个外部前台包；不会把姚广孝自己当成目标。
     */
    fun learnNow(pkg: String = ""): Boolean {
        if (!store.learnEnabled()) return false
        val target = pkg.ifBlank { lastExternalPkg }
        if (target.isBlank() || target == context.packageName) return false
        scope.launch {
            val cached = windows[target]?.nodes.orEmpty()
            val version = versionCode(target)
            val uiHits = matchUi(cached)
            if (uiHits.isNotEmpty()) store.record(target, version, uiHits, "ui", force = true)
            val manifest = manifestHits(target)
            if (manifest.isNotEmpty()) store.record(target, version, manifest, "manifest", force = true)
            if (uiHits.isEmpty() && manifest.isEmpty()) store.enqueue(target, version)
            store.setCurrentPackage(target)
        }
        return true
    }

    fun refresh() {
        scope.launch {
            store.refresh()
            store.reloadModuleStatus()
        }
    }

    fun reloadConfig() {
        store.reloadConfig()
    }

    fun reloadModuleStatus() {
        store.reloadModuleStatus()
    }

    fun setProbe(on: Boolean) {
        store.setConfig(store.config().copy(probe = on))
    }

    fun setLearnEnabled(on: Boolean) {
        store.setLearnEnabled(on)
    }

    fun setDiag(on: Boolean) {
        store.setDiag(on)
    }

    fun setAutoImport(on: Boolean) {
        store.setConfig(store.config().copy(autoImport = on))
    }

    /** L2 深度补扫开关；打开时若队列非空会立刻排一次 JobScheduler。 */
    fun setDeep(on: Boolean) {
        store.setConfig(store.config().copy(deep = on))
    }

    fun confirm(candidate: LearnCandidate) {
        store.confirm(candidate.domain, candidate.pkg, candidate.versionCode)
    }

    fun ignore(candidate: LearnCandidate) {
        store.ignore(candidate.domain, candidate.pkg, candidate.versionCode)
    }

    fun removeLearned(item: LearnedDomain) {
        store.removeLearned(item.domain, item.pkg)
    }

    private fun observe() {
        @Suppress("DEPRECATION")
        observer = object : FileObserver(dir, CREATE or CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                // FileObserver 回调在独立线程，任何一次坏文件/竞态都不能把进程带崩。
                runCatching {
                    when (path) {
                        "learn_request.json" -> handlePendingRequest()
                        "learn_config.json" -> store.reloadConfig()
                        "module_status.json" -> store.reloadModuleStatus()
                        // 后台 :learner 进程补扫完成后会写这几份文件；主进程还活着时及时重载
                        "candidates.tsv", "learned.tsv", "queue.tsv", "deep_last.tsv" -> refresh()
                    }
                }
            }
        }.also { runCatching { it.startWatching() } }
    }

    private fun handlePendingRequest() {
        val req = store.readPendingRequest() ?: return
        if (!store.consumeRequest(req.nonce)) return
        val result = if (!store.learnEnabled()) {
            "disabled"
        } else if (req.action == "learn_now") {
            if (learnNow(req.pkg)) "accepted" else "no-target"
        } else {
            "unsupported"
        }
        store.markRequest(req.nonce, req.action, result)
    }

    /**
     * 直接在节点列表上做 SDK 前缀匹配：不再先建 2×节点数的名字 List，
     * 也不让每个名字各自扫一遍整张表（catalog.matchInto 零分配比较前缀，见 SdkCatalog）。
     */
    private fun matchUi(nodes: List<UiNode>): List<SdkEntry> {
        if (nodes.isEmpty()) return emptyList()
        val out = LinkedHashMap<String, SdkEntry>()
        for (i in nodes.indices) {
            val n = nodes[i]
            n.viewId?.let { catalog.matchInto(it, out) }
            if (n.className.isNotEmpty()) catalog.matchInto(n.className, out)
        }
        return out.values.toList()
    }

    private fun manifestHits(pkg: String): List<SdkEntry> = runCatching {
        val pm = context.packageManager
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS
        val info = pm.getPackageInfo(pkg, flags)
        val classes = ArrayList<String>()
        info.activities?.forEach { it.name?.let(classes::add) }
        info.services?.forEach { it.name?.let(classes::add) }
        info.providers?.forEach { it.name?.let(classes::add) }
        info.applicationInfo?.className?.let(classes::add)
        catalog.matchAll(classes)
    }.getOrElse { emptyList() }

    /** 版本号缓存：同一次窗口事件里 L0 / L1 会多次问到同一个包，别重复跨进程查 PackageManager。 */
    private fun versionCode(pkg: String): Long {
        versionCodes[pkg]?.let { return it }
        val v = runCatching {
            val info = context.packageManager.getPackageInfo(pkg, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        }.getOrElse { 0L }
        if (versionCodes.size > 96) versionCodes.clear()
        versionCodes[pkg] = v
        return v
    }

    private fun isInteractive(): Boolean = runCatching {
        context.getSystemService(PowerManager::class.java)?.isInteractive ?: true
    }.getOrDefault(true)

    private fun trimWindows() {
        if (windows.size <= WINDOW_CACHE) return
        val oldest = windows.minByOrNull { it.value.at }?.key ?: return
        windows.remove(oldest)
    }

    private companion object {
        const val WINDOW_CACHE = 8
        const val WINDOW_CACHE_MS = 1_000L
        const val HEARTBEAT_MS = 15_000L
        const val HEARTBEAT_SCREEN_OFF_MS = 60_000L
    }
}
