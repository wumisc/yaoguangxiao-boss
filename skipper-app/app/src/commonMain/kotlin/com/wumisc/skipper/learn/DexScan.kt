package com.wumisc.skipper.learn

/**
 * 广告品牌标注表的一项：域名里出现 token（按标签边界匹配），就标成对应 SDK。
 * token 来自两类来源：ad_brands.tsv 的品牌词，以及 sdk_domains.tsv 里已登记的广告域名。
 */
data class AdMarker(val token: String, val sdk: String, val confidence: Double)

/**
 * 只读广告品牌表。没有正则、没有模糊子串：token 两侧不能紧挨字母/数字，
 * 所以 `gdt` 不会命中 `xxgdtxx.com`，`pangolin` 能命中 `pangolin-sdk-toutiao.com`。
 */
class AdBrandCatalog(markers: List<AdMarker>) {

    val markers: List<AdMarker> = markers
        .map { it.copy(token = it.token.trim().trim('.').lowercase()) }
        .filter { it.token.length >= 3 && it.sdk.isNotBlank() }
        .distinctBy { it.token }
        .sortedByDescending { it.token.length }

    fun label(domain: String): AdHit? {
        val d = domain.trim().trim('.').lowercase()
        if (d.length < 4 || d.length > 253) return null
        if (!SdkCatalog.isValidDomain(d) || LearnRules.isProtected(d)) return null
        for (m in markers) {
            if (containsBoundary(d, m.token)) return AdHit(d, m.sdk, m.confidence)
        }
        return null
    }

    companion object {
        /** ad_brands.tsv：token<TAB>sdk<TAB>confidence（confidence 可省略，默认 0.86）。 */
        fun parseBrands(text: String): List<AdMarker> {
            val out = ArrayList<AdMarker>()
            text.lineSequence().forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val f = line.split('\t')
                if (f.size < 2) return@forEach
                val token = f[0].trim().lowercase()
                val sdk = f[1].trim()
                val conf = f.getOrNull(2)?.trim()?.toDoubleOrNull() ?: 0.86
                if (token.length >= 3 && sdk.isNotEmpty()) out += AdMarker(token, sdk, conf)
            }
            return out
        }

        /** 用 assets 里的 ad_brands.tsv + sdk_domains.tsv 构建标注表。 */
        fun build(brandsText: String, sdkDomainsText: String): AdBrandCatalog {
            val all = ArrayList<AdMarker>()
            all += parseBrands(brandsText)
            sdkDomainsText.lineSequence().forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val f = line.split('\t')
                if (f.size < 3) return@forEach
                val sdk = f[1].trim()
                val domain = f[2].trim().lowercase()
                if (SdkCatalog.isValidDomain(domain)) all += AdMarker(domain, sdk, 0.95)
            }
            return AdBrandCatalog(all)
        }

        private fun containsBoundary(hay: String, needle: String): Boolean {
            if (needle.isEmpty()) return false
            var from = 0
            while (true) {
                val i = hay.indexOf(needle, from)
                if (i < 0) return false
                val e = i + needle.length
                val okL = i == 0 || !hay[i - 1].isLetterOrDigit()
                val okR = e == hay.length || !hay[e].isLetterOrDigit()
                if (okL && okR) return true
                from = i + 1
            }
        }
    }
}

/**
 * dex 字符串流式扫描器（纯 Kotlin，JVM 可直接测）。
 *
 * 调用方按顺序喂小块字节；扫描器自己把末尾没结束的域名片段留到下一块拼完整，
 * 域名跨块既不会漏、也不会被切出半个假域名。只保留命中广告品牌表的域名，不保存 dex 原文，也不落盘。
 */
class DexStreamScanner(private val catalog: AdBrandCatalog, private val maxHits: Int = 200) {
    private val hits = LinkedHashMap<String, AdHit>()
    private val lookedUp = HashSet<String>()
    private var carry = ByteArray(0)

    var bytesScanned: Long = 0
        private set

    fun feed(chunk: ByteArray, length: Int = chunk.size) {
        val n = minOf(length, chunk.size)
        if (n <= 0) return
        val buf = ByteArray(carry.size + n)
        System.arraycopy(carry, 0, buf, 0, carry.size)
        System.arraycopy(chunk, 0, buf, carry.size, n)
        bytesScanned += n
        // 末尾如果是一个还没结束的域名（下一块可能还有后半截），先不扫描，留到下一块拼完整，
        // 这样既不会把半个域名当成命中，也不会漏掉跨块的域名。
        var cut = buf.size
        while (cut > 0 && buf.size - cut < MAX_CARRY && isDomainByte(buf[cut - 1])) cut--
        if (cut > 0) scanText(String(buf, 0, cut, Charsets.ISO_8859_1))
        val from = maxOf(cut, buf.size - MAX_CARRY)
        carry = buf.copyOfRange(from, buf.size)
    }

    fun hits(): List<AdHit> = hits.values.toList()

    private fun scanText(text: String) {
        if (text.isEmpty()) return
        val lower = text.lowercase()
        for (m in catalog.markers) {
            var from = 0
            while (true) {
                val i = lower.indexOf(m.token, from)
                if (i < 0) break
                from = i + 1
                val e = i + m.token.length
                // 标签边界：token 两侧不能紧挨字母/数字
                if (i > 0 && lower[i - 1].isLetterOrDigit()) continue
                if (e < lower.length && lower[e].isLetterOrDigit()) continue
                var l = i
                while (l > 0 && isDomainChar(lower[l - 1])) l--
                var r = e
                while (r < lower.length && isDomainChar(lower[r])) r++
                val raw = lower.substring(l, r).trim('.', '-')
                consider(raw)
            }
        }
    }

    private fun consider(raw: String) {
        if (raw.length < 4 || raw.length > 253) return
        if (!lookedUp.add(raw)) return
        // 占用上限：dex 里点的类名很多，避免为去重无限堆字符串
        if (lookedUp.size > 30_000) lookedUp.clear()
        val hit = catalog.label(raw) ?: return
        if (hits.size < maxHits) hits.putIfAbsent(hit.domain, hit)
    }

    private fun isDomainChar(c: Char): Boolean = c.isLetterOrDigit() || c == '.' || c == '-' || c == '_'

    private fun isDomainByte(b: Byte): Boolean = isDomainChar((b.toInt() and 0xFF).toChar())

    companion object {
        /** 跨块残留的最长域名片段（合法域名 ≤253）。 */
        const val MAX_CARRY = 512
    }
}