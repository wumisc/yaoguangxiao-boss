package com.wumisc.skipper.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.wumisc.skipper.learn.AdHit
import com.wumisc.skipper.learn.DeepLast
import com.wumisc.skipper.learn.LearnCandidate
import com.wumisc.skipper.learn.LearnConfig
import com.wumisc.skipper.learn.LearnJobScheduler
import com.wumisc.skipper.learn.LearnContract
import com.wumisc.skipper.learn.LearnRequest
import com.wumisc.skipper.learn.LearnTsv
import com.wumisc.skipper.learn.LearnUiState
import com.wumisc.skipper.learn.LearnedDomain
import com.wumisc.skipper.learn.LearnQueueItem
import com.wumisc.skipper.learn.LearnRules
import com.wumisc.skipper.learn.ModuleStatus
import com.wumisc.skipper.learn.SdkEntry
import com.wumisc.skipper.learn.SdkCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * App 侧的唯一学习存储。所有跨进程边界都在 files/learn/ 下：
 * learned.tsv 给模块读，learn_config.json 双向读，module_status.json 只读。
 *
 * 写盘全部走 IO 线程；TSV/JSON 先写临时文件再 rename，失败保留旧文件。
 */
class LearnStore(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = File(context.filesDir, "learn").apply { mkdirs() }
    private val configFile = File(dir, "learn_config.json")
    private val candidatesFile = File(dir, "candidates.tsv")
    private val learnedFile = File(dir, "learned.tsv")
    private val queueFile = File(dir, "queue.tsv")
    private val statusFile = File(dir, "status.json")
    private val moduleFile = File(dir, "module_status.json")
    private val requestFile = File(dir, "learn_request.json")
    private val prefs = context.getSharedPreferences("learn", Context.MODE_PRIVATE)
    private val appVersionName by lazy {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
            .getOrElse { "" }
    }

    private val catalog: SdkCatalog = runCatching {
        SdkCatalog.parse(context.assets.open("learn/sdk_domains.tsv").bufferedReader().use { it.readText() })
    }.getOrElse { SdkCatalog(emptyList()) }

    @Volatile
    private var config = LearnConfig()
    private var candidates: List<LearnCandidate> = emptyList()
    private var learned: List<LearnedDomain> = emptyList()
    private var queue: List<LearnQueueItem> = emptyList()
    private var module = ModuleStatus()
    private var lastLearnAt = 0L
    private var lastScanAt = 0L
    private var deepLast = DeepLast()
    @Volatile
    private var lastStatusWrite = 0L
    @Volatile
    private var currentPkg = ""
    /** 上次 writeStatus 之后状态是否又变过：心跳据此决定「只 touch」还是「整份重写」。 */
    @Volatile
    private var statusDirty = true
    /** 状态变更版本号：写盘期间又有新变更时，写完不能把 dirty 清掉，交给下次心跳重写。 */
    @Volatile
    private var statusVersion = 0
    @Volatile
    private var lastError = ""
    private var lastHeartbeatAt = 0L
    private var lastRequestNonce = ""
    private var lastRequestAt = 0L
    private var lastRequestResult = ""
    private var batteryCache = 0
    private var batteryAt = 0L
    private var thermalCache = 0
    private var thermalAt = 0L

    private val _state = MutableStateFlow(LearnUiState())
    val state: StateFlow<LearnUiState> = _state.asStateFlow()

    init {
        // 主线程只读很小的配置并立刻发布首帧；candidates/learned/queue/module_status 的整表读盘
        // 放到 IO 线程，冷启动不再在 SkipperApp.onCreate 里同步读四份文件 + 同步写 status.json。
        ensureDefaultConfig()
        config = readConfig()
        publish()
        scope.launch {
            reloadFromDisk()
            publish()
            writeStatus(force = true)
            syncJob()
        }
    }

    fun catalog(): SdkCatalog = catalog

    /** 只读当前配置，不触发磁盘。 */
    fun config(): LearnConfig = config

    fun learnEnabled(): Boolean = config.learnEnabled

    fun diagEnabled(): Boolean = config.diag

    @Synchronized
    fun setConfig(next: LearnConfig) {
        config = next.copy(updatedAt = System.currentTimeMillis() / 1000)
        publish()
        syncJob()
        scope.launch { writeConfig() }
    }

    /** 队列里有待扫包且深度补扫开着时，排一次 JobScheduler（只在充电+空闲时跑）；否则撤销。 */
    @Synchronized
    private fun syncJob() {
        if (config.learnEnabled && config.deep && queue.isNotEmpty()) LearnJobScheduler.schedule(context)
        else LearnJobScheduler.cancel(context)
    }

    @Synchronized
    fun setLearnEnabled(on: Boolean) {
        if (config.learnEnabled == on) return
        setConfig(config.copy(learnEnabled = on))
    }

    @Synchronized
    fun setDiag(on: Boolean) {
        if (config.diag == on) return
        setConfig(config.copy(diag = on))
    }

    /**
     * 无障碍主线程每条内容事件都会调到这里。
     * 绝大多数时候包名没变：@Volatile 读一下直接返回，不去抢 LearnStore 的锁——
     * 否则后台 writeStatus / writeCandidates 持锁写盘时会把主线程卡在锁上。
     */
    fun setCurrentPackage(pkg: String) {
        if (pkg == currentPkg) return
        synchronized(this) {
            if (pkg == currentPkg) return
            currentPkg = pkg
            publish()
        }
    }

    /** 记一批同一窗口/同一清单命中的 SDK。同一批内同一域名只算一次。 */
    @Synchronized
    fun record(pkg: String, versionCode: Long, hits: List<SdkEntry>, source: String, force: Boolean = false) {
        if (!config.learnEnabled) return
        if ((!config.probe && !force) || pkg.isBlank() || hits.isEmpty()) return
        val nowSec = System.currentTimeMillis() / 1000
        val unique = LinkedHashMap<String, AdHit>()
        hits.forEach { e ->
            val d = e.domain.trim().trim('.').lowercase()
            if (!SdkCatalog.isValidDomain(d) || LearnRules.isProtected(d)) return@forEach
            unique[d] = AdHit(d, e.sdk, LearnRules.confidenceOf(source))
        }
        if (unique.isEmpty()) return

        val (next, nextLearned) = LearnRules.applyHits(
            candidates = candidates,
            learned = learned,
            hits = unique.values.toList(),
            pkg = pkg,
            versionCode = versionCode,
            source = source,
            nowSec = nowSec,
            autoImport = config.autoImport,
        )
        candidates = next
        learned = nextLearned
        lastLearnAt = nowSec
        publish()
        scope.launch {
            writeCandidates()
            writeLearned()
            writeStatus()
        }
    }

    /** 无 L0/L1 命中时把包放进 L2 队列；同包同版本只排一次。 */
    @Synchronized
    fun enqueue(pkg: String, versionCode: Long, reason: String = "no-l0-l1") {
        if (!config.learnEnabled) return
        if (pkg.isBlank()) return
        if (queue.any { it.pkg == pkg && it.versionCode == versionCode }) return
        queue = (queue + LearnQueueItem(pkg, versionCode, reason, System.currentTimeMillis() / 1000))
            .takeLast(QUEUE_LIMIT)
        publish()
        scope.launch { writeQueue() }
        syncJob()
    }

    @Synchronized
    fun confirm(domain: String, pkg: String, versionCode: Long) {
        val idx = candidates.indexOfFirst { it.domain == domain && it.pkg == pkg && it.versionCode == versionCode }
        if (idx < 0) return
        val c = candidates[idx].copy(state = LearnCandidate.STATE_CONFIRMED, lastSeenAt = System.currentTimeMillis() / 1000)
        candidates = candidates.toMutableList().also { it[idx] = c }
        addLearned(c, force = true)
        lastLearnAt = c.lastSeenAt
        publish()
        scope.launch {
            writeCandidates()
            writeLearned()
            writeStatus()
        }
    }

    @Synchronized
    fun ignore(domain: String, pkg: String, versionCode: Long) {
        val idx = candidates.indexOfFirst { it.domain == domain && it.pkg == pkg && it.versionCode == versionCode }
        if (idx < 0) return
        candidates = candidates.toMutableList().also {
            it[idx] = it[idx].copy(state = LearnCandidate.STATE_IGNORED)
        }
        learned = learned.filterNot { it.domain == domain && it.pkg == pkg }
        publish()
        scope.launch {
            writeCandidates()
            writeLearned()
            writeStatus()
        }
    }

    @Synchronized
    fun removeLearned(domain: String, pkg: String) {
        learned = learned.filterNot { it.domain == domain && it.pkg == pkg }
        publish()
        scope.launch { writeLearned(); writeStatus() }
    }

    @Synchronized
    fun reloadConfig() {
        config = readConfig()
        publish()
    }

    @Synchronized
    fun reloadModuleStatus() {
        module = readModuleStatus()
        publish()
    }

    @Synchronized
    fun refresh() {
        reloadFromDisk()
        publish()
    }

    fun readPendingRequest(): LearnRequest? = runCatching {
        if (!requestFile.exists()) return null
        val o = JSONObject(requestFile.readText())
        LearnRequest(
            action = o.optString("action", "learn_now"),
            pkg = o.optString("pkg", ""),
            nonce = o.optString("nonce", ""),
            at = o.optLong("at", 0L),
        )
    }.getOrNull()

    fun consumeRequest(nonce: String): Boolean {
        if (nonce.isBlank()) return false
        if (prefs.getString(KEY_LAST_NONCE, "") == nonce) return false
        prefs.edit().putString(KEY_LAST_NONCE, nonce).apply()
        runCatching { requestFile.delete() }
        return true
    }

    /** 回执：让模块 WebUI 能确认请求真的被 App 消费，而不是只写了一个文件。 */
    @Synchronized
    fun markRequest(nonce: String, action: String, result: String) {
        lastRequestNonce = nonce
        lastRequestAt = System.currentTimeMillis() / 1000
        lastRequestResult = action + ":" + result
        publish()
        scope.launch { writeStatus(force = true) }
    }

    /**
     * 心跳：即使学习状态没有变化，也让模块能判断 App 仍然活着。
     * v2.0：状态没变时不再每 15 秒重写整份 status.json（JSONObject 构造 + 写临时文件 + rename 全套闪存 IO），
     * 只更新文件 mtime（setLastModified，一次元数据 touch）——模块的 appFresh 看的就是 stat mtime，
     * 判定完全一致；只有状态真的变过（statusDirty）或文件不在时才整份重写。
     */
    @Synchronized
    fun heartbeat() {
        val now = System.currentTimeMillis()
        lastHeartbeatAt = now / 1000
        if (!statusDirty && statusFile.exists() && runCatching { statusFile.setLastModified(now) }.getOrDefault(false)) {
            return
        }
        writeStatus(force = true)
    }

    private fun addLearned(c: LearnCandidate, force: Boolean = false) {
        if (!force && !config.autoImport) return
        if (LearnRules.isProtected(c.domain)) return
        val item = LearnedDomain(
            domain = c.domain,
            sdk = c.sdk,
            pkg = c.pkg,
            source = c.source,
            confidence = when (c.source) {
                "manifest" -> 0.95
                "dex" -> 0.88
                else -> 0.92
            },
            updatedAt = System.currentTimeMillis() / 1000,
        )
        val rest = learned.filterNot { it.domain == item.domain && it.pkg == item.pkg }
        learned = (rest + item).sortedByDescending { it.updatedAt }.take(LearnRules.LEARNED_LIMIT)
    }

    private fun reloadFromDisk() {
        config = readConfig()
        candidates = runCatching { LearnTsv.decodeCandidates(candidatesFile.readText()) }.getOrElse { emptyList() }
        learned = runCatching { LearnTsv.decodeLearned(learnedFile.readText()) }.getOrElse { emptyList() }
        queue = runCatching { LearnTsv.decodeQueue(queueFile.readText()) }.getOrElse { emptyList() }
        deepLast = runCatching { LearnRules.decodeDeepLast(File(dir, "deep_last.tsv").readText()) }.getOrElse { DeepLast() }
        module = readModuleStatus()
        syncJob()
    }

    private fun ensureDefaultConfig() {
        if (configFile.exists()) return
        writeConfigBlocking(LearnConfig(updatedAt = System.currentTimeMillis() / 1000))
    }

    private fun readConfig(): LearnConfig = runCatching {
        if (!configFile.exists()) return LearnConfig()
        val o = JSONObject(configFile.readText())
        LearnConfig(
            learnEnabled = o.optBoolean("learnEnabled", true),
            diag = o.optBoolean("diag", true),
            probe = o.optBoolean("probe", true),
            deep = o.optBoolean("deep", true),
            autoImport = o.optBoolean("autoImport", true),
            autoApply = o.optBoolean("autoApply", true),
            deepMaxPerDay = o.optInt("deepMaxPerDay", 1),
            thermalLimit = o.optInt("thermalLimit", 2),
            updatedAt = o.optLong("updatedAt", 0L),
        )
    }.getOrElse { LearnConfig() }

    private fun writeConfig() = writeConfigBlocking(config)

    private fun writeConfigBlocking(cfg: LearnConfig) {
        val o = JSONObject()
            .put("schema", 2)
            .put("link", 2)
            .put("learnEnabled", cfg.learnEnabled)
            .put("diag", cfg.diag)
            .put("probe", cfg.probe)
            .put("deep", cfg.deep)
            .put("autoImport", cfg.autoImport)
            .put("autoApply", cfg.autoApply)
            .put("deepMaxPerDay", cfg.deepMaxPerDay)
            .put("thermalLimit", cfg.thermalLimit)
            .put("updatedAt", cfg.updatedAt)
        atomicWrite(configFile, o.toString())
    }

    private fun writeCandidates() = atomicWrite(candidatesFile, LearnTsv.encodeCandidates(candidates))
    private fun writeLearned() = atomicWrite(learnedFile, LearnTsv.encodeLearned(learned))
    private fun writeQueue() = atomicWrite(queueFile, LearnTsv.encodeQueue(queue))

    private fun readModuleStatus(): ModuleStatus = runCatching {
        if (!moduleFile.exists()) return ModuleStatus()
        val o = JSONObject(moduleFile.readText())
        val err = o.optString("error", "")
        ModuleStatus(
            schema = o.optInt("schema", 1),
            moduleVersion = o.optString("moduleVersion", ""),
            lastImportAt = o.optLong("lastImportAt", 0L),
            lastAttemptAt = o.optLong("lastAttemptAt", o.optLong("lastImportAt", 0L)),
            ok = o.optBoolean("ok", err.isBlank()),
            newCount = o.optInt("newCount", 0),
            totalLearned = o.optInt("totalLearned", 0),
            mounted = o.optBoolean("mounted", false),
            autoApply = o.optBoolean("autoApply", true),
            rules = o.optInt("rules", 0),
            error = err,
        )
    }.getOrElse { ModuleStatus() }

    @Synchronized
    private fun writeStatus(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastStatusWrite < STATUS_INTERVAL_MS) return
        lastStatusWrite = now
        lastHeartbeatAt = now / 1000
        val snapshot = _state.value
        val versionAtBuild = statusVersion
        val o = JSONObject()
            .put("schema", LearnContract.VERSION)
            .put("link", LearnContract.VERSION)
            .put("appVersion", appVersion())
            .put("running", true)
            .put("phase", "idle")
            .put("heartbeatAt", lastHeartbeatAt)
            .put("learnEnabled", snapshot.config.learnEnabled)
            .put("diag", snapshot.config.diag)
            .put("probe", snapshot.config.probe)
            .put("deep", snapshot.config.deep)
            .put("queue", snapshot.queue.size)
            .put("candidates", snapshot.candidateCount)
            .put("learned", snapshot.learned.size)
            .put("lastLearnAt", snapshot.lastLearnAt)
            .put("lastScanAt", snapshot.lastScanAt)
            .put("deepAt", snapshot.deepAt)
            .put("deepPkg", snapshot.deepPkg)
            .put("deepHits", snapshot.deepHits)
            .put("deepResult", snapshot.deepResult)
            .put("lastRequestNonce", lastRequestNonce)
            .put("lastRequestAt", lastRequestAt)
            .put("lastRequestResult", lastRequestResult)
            .put("thermal", snapshot.thermal)
            .put("battery", snapshot.battery)
            .put("error", snapshot.error)
        atomicWrite(statusFile, o.toString())
        if (versionAtBuild == statusVersion) statusDirty = false
    }

    private fun publish() {
        _state.value = LearnUiState(
            config = config,
            candidates = candidates,
            learned = learned,
            queue = queue,
            module = module,
            lastLearnAt = lastLearnAt,
            lastScanAt = lastScanAt,
            deepAt = deepLast.at,
            deepPkg = deepLast.pkg,
            deepHits = deepLast.hits,
            deepResult = deepLast.result,
            thermal = thermalStatus(),
            battery = batteryPercent(),
            error = lastError,
            currentPkg = currentPkg,
        )
        statusVersion++
        statusDirty = true
        // 状态写盘节流，且绝不占用调用线程（无障碍主线程 / Compose 主线程）；
        // 5s 节流窗口内连发射也不发，切 App 不再每次唤醒 IO 线程。
        // 被节流跳过的变更由下一次 publish 或心跳（看到 statusDirty=true 会整份重写）兜底落盘。
        if (System.currentTimeMillis() - lastStatusWrite >= STATUS_INTERVAL_MS) scope.launch { writeStatus() }
    }

    private fun appVersion(): String = appVersionName

    private fun batteryPercent(): Int {
        val now = System.currentTimeMillis()
        if (now - batteryAt < SENSOR_CACHE_MS) return batteryCache
        val value = runCatching {
            val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level < 0) 0 else (level * 100 / scale.coerceAtLeast(1))
        }.getOrElse { 0 }
        batteryAt = now
        batteryCache = value
        return value
    }

    private fun thermalStatus(): Int {
        val now = System.currentTimeMillis()
        if (now - thermalAt < SENSOR_CACHE_MS) return thermalCache
        val value = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0
            } else 0
        }.getOrElse { 0 }
        thermalAt = now
        thermalCache = value
        return value
    }

    /**
     * 写盘只锁独立的 ioLock，不再占用 LearnStore 实例锁：
     * writeCandidates / writeLearned 在 IO 协程里整表写盘时，无障碍主线程/界面线程上的
     * record() / confirm() 之类的状态更新方法不会被文件 IO 堵住。
     */
    private val ioLock = Any()

    private fun atomicWrite(file: File, text: String) {
        synchronized(ioLock) {
            runCatching {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) {
                    file.writeText(text)
                    tmp.delete()
                }
            }.onFailure { lastError = it.message.orEmpty() }
        }
    }

    companion object {
        private const val QUEUE_LIMIT = LearnRules.QUEUE_LIMIT
        private const val STATUS_INTERVAL_MS = 5_000L
        private const val SENSOR_CACHE_MS = 30_000L
        private const val KEY_LAST_NONCE = "last_nonce"

    }
}
