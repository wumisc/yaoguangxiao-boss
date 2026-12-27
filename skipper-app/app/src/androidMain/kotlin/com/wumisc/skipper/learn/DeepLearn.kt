package com.wumisc.skipper.learn

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.PowerManager
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile

/**
 * 只读 APK 里的 classes*.dex 字符串流，按 64KB 分块喂给 [DexStreamScanner]。
 * 不开子进程、不写临时 dex 文件、不联网；内存里只有一块 64KB 缓冲和命中集合。
 */
object DeepApkScanner {
    class Budget(val maxBytes: Long, val maxMillis: Long)
    data class Outcome(val bytes: Long, val aborted: String)

    fun scan(
        files: List<File>,
        scanner: DexStreamScanner,
        budget: Budget,
        shouldStop: () -> Boolean,
    ): Outcome {
        val start = System.currentTimeMillis()
        var total = 0L
        var opened = 0
        val buf = ByteArray(CHUNK)
        for (f in files) {
            if (total >= budget.maxBytes) return Outcome(total, "bytes")
            if (System.currentTimeMillis() - start >= budget.maxMillis) return Outcome(total, "time")
            if (shouldStop()) return Outcome(total, "thermal")
            val zip = runCatching { ZipFile(f) }.getOrNull() ?: continue
            opened++
            try {
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (e.isDirectory || !DEX_ENTRY.matches(e.name)) continue
                    val ins = runCatching { zip.getInputStream(e).buffered() }.getOrNull() ?: continue
                    try {
                        while (true) {
                            if (total >= budget.maxBytes) return Outcome(total, "bytes")
                            if (System.currentTimeMillis() - start >= budget.maxMillis) return Outcome(total, "time")
                            if (shouldStop()) return Outcome(total, "thermal")
                            val n = runCatching { ins.read(buf) }.getOrNull() ?: -1
                            if (n <= 0) break
                            val allowed = minOf(n.toLong(), budget.maxBytes - total).toInt()
                            scanner.feed(buf, allowed)
                            total += allowed
                            if (allowed < n) return Outcome(total, "bytes")
                        }
                    } finally {
                        runCatching { ins.close() }
                    }
                }
            } finally {
                runCatching { zip.close() }
            }
        }
        return Outcome(total, if (opened == 0) "io" else "ok")
    }

    private const val CHUNK = 64 * 1024
    private val DEX_ENTRY = Regex("^classes\\d*\\.dex$")
}

/**
 * 后台 L2 深度补扫（只在 :learner 进程里被 LearnJobService 调用）。
 *
 * 流程：读 config → 电/温/每日配额闸门 → 取队列第一个包 → 流式扫 dex →
 * 用 [LearnRules] 标注合并 candidates.tsv / learned.tsv → 出队、记配额、写 deep_last.tsv。
 * 所有写盘都是 tmp + rename，失败保留旧文件；不碰主进程的 status.json。
 */
object DeepLearnRunner {
    private const val MAX_DEX_BYTES = 24L * 1024 * 1024
    private const val MAX_SCAN_MS = 10_000L
    private const val MIN_BATTERY = 30
    private const val RETRY_BUSY_MS = 30 * 60_000L
    private const val RETRY_THERMAL_MS = 2 * 60 * 60_000L

    @Volatile
    private var stopRequested = false

    fun resetStop() {
        stopRequested = false
    }

    fun requestStop() {
        stopRequested = true
    }

    private data class Cfg(
        val learnEnabled: Boolean,
        val deep: Boolean,
        val autoImport: Boolean,
        val deepMaxPerDay: Int,
        val thermalLimit: Int,
    )

    /**
     * 跑一轮补扫（最多 1 个包）。
     * @return 下一次建议的最短延迟（毫秒）；null 表示不需要再排。
     */
    fun run(context: Context): Long? {
        val dir = File(context.filesDir, "learn").apply { mkdirs() }
        val cfg = readConfig(File(dir, "learn_config.json"))
        if (!cfg.learnEnabled || !cfg.deep) return null

        val queueFile = File(dir, "queue.tsv")
        val queue = runCatching { LearnTsv.decodeQueue(queueFile.readText()) }.getOrElse { emptyList() }
        if (queue.isEmpty()) return null

        val today = LocalDate.now().toString()
        val dayFile = File(dir, "deep_day.txt")
        val (day, count) = readDay(dayFile)
        val used = if (day == today) count else 0
        if (used >= cfg.deepMaxPerDay) return millisUntilTomorrow()

        if (batteryPercent(context) < MIN_BATTERY) return 60 * 60_000L
        if (thermalTooHigh(context, cfg.thermalLimit)) {
            writeLast(dir, System.currentTimeMillis() / 1000, queue.first().pkg, 0, "thermal")
            return RETRY_THERMAL_MS
        }

        val item = queue.first()
        val nowSec = System.currentTimeMillis() / 1000
        val apkFiles = apkFilesOf(context.packageManager, item.pkg)
        if (apkFiles.isEmpty()) {
            // 应用已卸载或拿不到 APK：记账后移除，不反复重试
            atomicWrite(queueFile, LearnTsv.encodeQueue(queue.drop(1)))
            writeLast(dir, nowSec, item.pkg, 0, "no-apk")
            return nextDelay(used, cfg.deepMaxPerDay, queue.drop(1).isNotEmpty())
        }

        val scanner = DexStreamScanner(brandCatalog(context))
        val outcome = DeepApkScanner.scan(
            apkFiles,
            scanner,
            DeepApkScanner.Budget(MAX_DEX_BYTES, MAX_SCAN_MS),
        ) { stopRequested || thermalTooHigh(context, cfg.thermalLimit) }

        if (outcome.aborted == "thermal") {
            // 温度上来/系统收回：不扣配额、不丢队列，过会儿再来
            writeLast(dir, nowSec, item.pkg, scanner.hits().size, "thermal")
            return RETRY_THERMAL_MS
        }

        val hits = scanner.hits()
        val candFile = File(dir, "candidates.tsv")
        val learnedFile = File(dir, "learned.tsv")
        val oldCands = runCatching { LearnTsv.decodeCandidates(candFile.readText()) }.getOrElse { emptyList() }
        val oldLearned = runCatching { LearnTsv.decodeLearned(learnedFile.readText()) }.getOrElse { emptyList() }
        val (newCands, newLearned) = LearnRules.applyHits(
            candidates = oldCands,
            learned = oldLearned,
            hits = hits,
            pkg = item.pkg,
            versionCode = item.versionCode,
            source = "dex",
            nowSec = nowSec,
            autoImport = cfg.autoImport,
        )
        atomicWrite(candFile, LearnTsv.encodeCandidates(newCands))
        atomicWrite(learnedFile, LearnTsv.encodeLearned(newLearned))

        // 完整扫完、或碰到字节/时间上限都出队：不再对同一个包反复耗电
        val rest = queue.drop(1)
        atomicWrite(queueFile, LearnTsv.encodeQueue(rest))

        val result = when (outcome.aborted) {
            "bytes", "time" -> "partial"
            "io" -> "no-apk"
            else -> "ok"
        }
        val nextUsed = if (result == "no-apk") used else used + 1
        if (nextUsed != used) writeDay(dayFile, today, nextUsed)
        writeLast(dir, nowSec, item.pkg, hits.size, result)
        return nextDelay(nextUsed, cfg.deepMaxPerDay, rest.isNotEmpty())
    }

    private fun nextDelay(used: Int, maxPerDay: Int, hasQueue: Boolean): Long? {
        if (!hasQueue) return null
        return if (used >= maxPerDay) millisUntilTomorrow() else RETRY_BUSY_MS
    }

    private fun millisUntilTomorrow(): Long {
        val next = LocalDate.now().plusDays(1)
            .atStartOfDay(java.time.ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        return (next - System.currentTimeMillis() + 5 * 60_000L).coerceAtLeast(60_000L)
    }

    private fun readConfig(file: File): Cfg = runCatching {
        if (!file.exists()) return@runCatching Cfg(true, true, true, 1, 2)
        val o = JSONObject(file.readText())
        Cfg(
            learnEnabled = o.optBoolean("learnEnabled", true),
            deep = o.optBoolean("deep", true),
            autoImport = o.optBoolean("autoImport", true),
            deepMaxPerDay = o.optInt("deepMaxPerDay", 1).coerceAtLeast(1),
            thermalLimit = o.optInt("thermalLimit", 2),
        )
    }.getOrElse { Cfg(true, true, true, 1, 2) }

    private fun readDay(file: File): Pair<String, Int> = runCatching {
        val f = file.readText().trim().split('\t')
        (f.getOrNull(0) ?: "") to (f.getOrNull(1)?.toIntOrNull() ?: 0)
    }.getOrElse { "" to 0 }

    private fun writeDay(file: File, day: String, count: Int) {
        atomicWrite(file, "$day\t$count\n")
    }

    private fun writeLast(dir: File, at: Long, pkg: String, hits: Int, result: String) {
        atomicWrite(File(dir, "deep_last.tsv"), LearnRules.encodeDeepLast(DeepLast(at, pkg, hits, result)))
    }

    private fun apkFilesOf(pm: PackageManager, pkg: String): List<File> {
        val info = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull() ?: return emptyList()
        val ai = info.applicationInfo ?: return emptyList()
        val paths = ArrayList<String>()
        ai.sourceDir?.let(paths::add)
        ai.splitSourceDirs?.filterNotNull()?.let(paths::addAll)
        return paths.distinct().map { File(it) }.filter { it.exists() && it.canRead() }
    }

    private fun brandCatalog(context: Context): AdBrandCatalog = runCatching {
        val assets = context.assets
        val brands = assets.open("learn/ad_brands.tsv").bufferedReader().use { it.readText() }
        val sdk = assets.open("learn/sdk_domains.tsv").bufferedReader().use { it.readText() }
        AdBrandCatalog.build(brands, sdk)
    }.getOrElse { AdBrandCatalog(emptyList()) }

    private fun batteryPercent(context: Context): Int = runCatching {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (level < 0) 100 else (level * 100 / scale.coerceAtLeast(1))
    }.getOrDefault(100)

    private fun thermalTooHigh(context: Context, limit: Int): Boolean {
        if (limit <= 0) return false
        val status = runCatching {
            context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0
        }.getOrDefault(0)
        return status >= limit
    }

    private fun atomicWrite(file: File, text: String) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        }
    }
}