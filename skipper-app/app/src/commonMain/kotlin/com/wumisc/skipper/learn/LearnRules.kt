package com.wumisc.skipper.learn

/** 一条广告命中（L0 界面 / L1 清单 / L2 dex 共用）。 */
data class AdHit(val domain: String, val sdk: String, val confidence: Double = 0.0)

/** 后台深度补扫最近一次结果，模块和界面用来展示「学到了什么」。 */
data class DeepLast(
    val at: Long = 0,
    val pkg: String = "",
    val hits: Int = 0,
    val result: String = "",
)

/**
 * 学习合并规则（纯逻辑，不依赖 Android）。
 *
 * 主进程的 [LearnStore] 与后台 :learner 进程的 DeepLearnRunner 共用这一份实现，
 * 保证「界面/清单探针」和「APK 字符串补扫」的确认、标注、入库行为完全一致。
 */
object LearnRules {
    const val CONFIRM_COUNT = 2
    const val CANDIDATE_LIMIT = 2000
    const val LEARNED_LIMIT = 2000
    const val QUEUE_LIMIT = 50

    private val PROTECTED = listOf(
        "qq.com", "baidu.com", "alibaba.com", "alipay.com", "taobao.com", "tmob.com",
        "jd.com", "weibo.com", "weixin.qq.com", "tencent.com", "bytedance.com",
        "kuaishou.com", "google.com", "apple.com", "microsoft.com",
    )

    fun isProtected(domain: String): Boolean {
        val d = domain.lowercase()
        return PROTECTED.any { d == it || d.endsWith(".$it") }
    }

    fun confidenceOf(source: String): Double = when (source) {
        "manifest" -> 0.95
        "dex" -> 0.88
        else -> 0.92
    }

    /**
     * 同一域名的确认规则（满足任一：
     * 1. 累计命中 >= 2 次；
     * 2. 出现在 >= 2 个不同 App；
     * 3. 同一 App 出现在 >= 2 个版本（或跨版本累计）。
     */
    fun isConfirmed(candidates: List<LearnCandidate>, domain: String): Boolean {
        var total = 0
        val pkgs = HashSet<String>()
        val versions = HashSet<String>()
        for (c in candidates) {
            if (c.domain != domain || c.state == LearnCandidate.STATE_IGNORED) continue
            total += c.count.coerceAtLeast(1)
            pkgs += c.pkg
            versions += c.pkg + "#" + c.versionCode
        }
        return total >= CONFIRM_COUNT || pkgs.size >= 2 || versions.size >= 2
    }

    fun sdkOf(candidates: List<LearnCandidate>, domain: String): String {
        for (c in candidates) {
            if (c.domain == domain && c.sdk.isNotBlank()) return c.sdk
        }
        return ""
    }

    /**
     * 把一批命中并入候选 / 已学。
     * @return 新的 (candidates, learned)；输入列表不会被修改。
     */
    fun applyHits(
        candidates: List<LearnCandidate>,
        learned: List<LearnedDomain>,
        hits: List<AdHit>,
        pkg: String,
        versionCode: Long,
        source: String,
        nowSec: Long,
        autoImport: Boolean,
    ): Pair<List<LearnCandidate>, List<LearnedDomain>> {
        if (pkg.isBlank() || hits.isEmpty()) return candidates to learned
        val next = ArrayList<LearnCandidate>(candidates.size + hits.size)
        next += candidates
        val touched = LinkedHashSet<String>()
        for (h in hits) {
            val d = h.domain.trim().trim('.').lowercase()
            if (!SdkCatalog.isValidDomain(d) || isProtected(d)) continue
            touched += d
            val idx = next.indexOfFirst { it.domain == d && it.pkg == pkg && it.versionCode == versionCode }
            if (idx >= 0) {
                val old = next[idx]
                if (old.state == LearnCandidate.STATE_IGNORED) continue
                next[idx] = old.copy(
                    sdk = h.sdk.ifBlank { old.sdk },
                    source = source,
                    count = old.count + 1,
                    lastSeenAt = nowSec,
                )
            } else {
                // 同一 App 手动忽略过的域名不再复活
                if (next.any { it.domain == d && it.pkg == pkg && it.state == LearnCandidate.STATE_IGNORED }) continue
                next += LearnCandidate(
                    domain = d,
                    sdk = h.sdk,
                    pkg = pkg,
                    versionCode = versionCode,
                    source = source,
                    count = 1,
                    lastSeenAt = nowSec,
                )
            }
        }

        // 证据够了就把该域名所有候选都标成 confirmed，并（按开关）写进 learned
        val confirmedDomains = touched.filter { isConfirmed(next, it) }
        for (d in confirmedDomains) {
            for (i in next.indices) {
                val c = next[i]
                if (c.domain == d && c.state == LearnCandidate.STATE_CANDIDATE) {
                    next[i] = c.copy(state = LearnCandidate.STATE_CONFIRMED)
                }
            }
        }

        var nextLearned = learned
        if (autoImport) {
            for (d in confirmedDomains) {
                val rows = next.filter { it.domain == d && it.state != LearnCandidate.STATE_IGNORED }
                for (r in rows) {
                    val item = LearnedDomain(
                        domain = d,
                        sdk = r.sdk.ifBlank { sdkOf(next, d) },
                        pkg = r.pkg,
                        source = r.source,
                        confidence = confidenceOf(r.source),
                        updatedAt = nowSec,
                    )
                    nextLearned = nextLearned.filterNot { it.domain == item.domain && it.pkg == item.pkg } + item
                }
            }
        }
        val trimmedLearned = nextLearned.sortedByDescending { it.updatedAt }.take(LEARNED_LIMIT)
        return trimCandidates(next) to trimmedLearned
    }

    fun trimCandidates(list: List<LearnCandidate>): List<LearnCandidate> {
        val live = list.filter { it.state != LearnCandidate.STATE_IGNORED }
            .sortedByDescending { it.lastSeenAt }
            .take(CANDIDATE_LIMIT)
        val ignored = list.filter { it.state == LearnCandidate.STATE_IGNORED }.takeLast(50)
        return (live + ignored).sortedByDescending { it.lastSeenAt }
    }

    fun encodeDeepLast(v: DeepLast): String = "${v.at}\t${v.pkg}\t${v.hits}\t${v.result}\n"

    fun decodeDeepLast(text: String): DeepLast {
        val f = text.trim().split('\t')
        if (f.size < 4) return DeepLast()
        return DeepLast(
            at = f[0].toLongOrNull() ?: 0L,
            pkg = f[1].trim(),
            hits = f[2].toIntOrNull() ?: 0,
            result = f[3].trim(),
        )
    }
}