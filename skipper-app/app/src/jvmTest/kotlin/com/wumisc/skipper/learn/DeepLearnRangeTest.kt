package com.wumisc.skipper.learn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepLearnRangeTest {

    private val brands = """
        # token	sdk	confidence
        doubleclick	google-ads	0.92
        pangolin	pangle	0.92
        gdt	tencent-ads	0.88
    """.trimIndent()

    private val sdkDomains = """
        com.bytedance.sdk.openadsdk	pangle	pangolin-sdk-toutiao.com
        com.foo.sdk	demo	demo-ads.example.com
    """.trimIndent()

    private fun catalog() = AdBrandCatalog.build(brands, sdkDomains)

    @Test
    fun `品牌标注按标签边界匹配且跳过保护域`() {
        val c = catalog()
        assertEquals("google-ads", c.label("googleads.g.doubleclick.net")?.sdk)
        assertEquals("pangle", c.label("pangolin-sdk-toutiao.com")?.sdk)
        assertEquals(0.95, c.label("demo-ads.example.com")!!.confidence, 0.0001)
        assertNull("gdt 不应命中 xxgdtxx.com", c.label("xxgdtxx.com"))
        assertNull("普通域名不标注", c.label("api.example.com"))
        assertNull("保护域不标注", c.label("foo.qq.com"))
        assertNull("裸域名坏格式不标注", c.label("bad"))
    }

    @Test
    fun `dex 流式扫描跨块域名不漏且同域名只标一次`() {
        val text = "Landroidx/Foo;https://ads.pangolin-sdk-toutiao.com/a.bc\u0000" +
            "com.tencent.gdt.Ad\u0000normal.api.example.com\u0000ads.pangolin-sdk-toutiao.com"
        val bytes = text.toByteArray(Charsets.ISO_8859_1)
        val scanner = DexStreamScanner(catalog())
        // 故意用 7 字节小块喂，把域名切得七零八落
        var off = 0
        while (off < bytes.size) {
            val n = minOf(7, bytes.size - off)
            scanner.feed(bytes.copyOfRange(off, off + n), n)
            off += n
        }
        val hits = scanner.hits()
        assertEquals(2, hits.size)
        assertTrue(hits.any { it.domain == "ads.pangolin-sdk-toutiao.com" && it.sdk == "pangle" })
        assertTrue(hits.any { it.domain == "com.tencent.gdt.ad" && it.sdk == "tencent-ads" })
        assertTrue(hits.none { it.domain.contains("example.com") })
        assertEquals(bytes.size.toLong(), scanner.bytesScanned)
    }

    @Test
    fun `跨 App 出现同一域名自动确认并写进已学`() {
        val hit = listOf(AdHit("ads.pangolin-sdk-toutiao.com", "pangle", 0.92))
        val (c1, l1) = LearnRules.applyHits(emptyList(), emptyList(), hit, "com.a", 1, "dex", 100, true)
        assertEquals(1, c1.size)
        assertEquals(LearnCandidate.STATE_CANDIDATE, c1[0].state)
        assertTrue(l1.isEmpty())

        val (c2, l2) = LearnRules.applyHits(c1, l1, hit, "com.b", 1, "dex", 200, true)
        assertEquals(2, c2.size)
        assertTrue(c2.all { it.state == LearnCandidate.STATE_CONFIRMED })
        assertEquals(setOf("com.a", "com.b"), l2.map { it.pkg }.toSet())
        assertTrue(l2.all { it.domain == "ads.pangolin-sdk-toutiao.com" && it.source == "dex" && it.sdk == "pangle" })
        assertEquals(0.88, l2[0].confidence, 0.0001)
    }

    @Test
    fun `同一包命中两次自动确认`() {
        val hit = listOf(AdHit("ads.doubleclick.net", "google-ads", 0.92))
        val (c1, _) = LearnRules.applyHits(emptyList(), emptyList(), hit, "com.a", 7, "ui", 100, true)
        val (c2, l2) = LearnRules.applyHits(c1, emptyList(), hit, "com.a", 7, "ui", 200, true)
        assertEquals(2, c2[0].count)
        assertEquals(LearnCandidate.STATE_CONFIRMED, c2[0].state)
        assertEquals(1, l2.size)
        assertEquals("ui", l2[0].source)
    }

    @Test
    fun `同一包两个版本自动确认`() {
        val hit = listOf(AdHit("ads.gdt.com", "tencent-ads", 0.88))
        val (c1, l1) = LearnRules.applyHits(emptyList(), emptyList(), hit, "com.a", 1, "manifest", 100, true)
        assertTrue(l1.isEmpty())
        val (c2, l2) = LearnRules.applyHits(c1, l1, hit, "com.a", 2, "manifest", 200, true)
        assertEquals(2, c2.size)
        assertTrue(c2.all { it.state == LearnCandidate.STATE_CONFIRMED })
        // 已学按「域名+包」去重，两个版本合并成一条并刷新到最新时间
        assertEquals(1, l2.size)
        assertTrue(l2.all { it.domain == "ads.gdt.com" && it.pkg == "com.a" && it.sdk == "tencent-ads" })
        assertEquals(200L, l2[0].updatedAt)
        assertEquals(0.95, l2[0].confidence, 0.0001)
    }

    @Test
    fun `手动忽略的域名不复活`() {
        val ignored = LearnCandidate(
            "ads.gdt.com", "tencent-ads", "com.a", 1, "ui", 1, 100,
            LearnCandidate.STATE_IGNORED,
        )
        val (c, l) = LearnRules.applyHits(
            listOf(ignored), emptyList(), listOf(AdHit("ads.gdt.com", "tencent-ads")),
            "com.a", 1, "dex", 200, true,
        )
        assertEquals(1, c.size)
        assertEquals(LearnCandidate.STATE_IGNORED, c[0].state)
        assertTrue(l.isEmpty())
    }

    @Test
    fun `保护域与通配域名不进入候选`() {
        val hits = listOf(
            AdHit("foo.qq.com", "tencent-ads"),
            AdHit("*.ads.example.com", "demo"),
            AdHit("ads.gdt.com", "tencent-ads"),
        )
        val (c, _) = LearnRules.applyHits(emptyList(), emptyList(), hits, "com.a", 1, "dex", 100, true)
        assertEquals(listOf("ads.gdt.com"), c.map { it.domain })
    }

    @Test
    fun `自动入库关闭时只标 confirmed 不写已学`() {
        val hit = listOf(AdHit("ads.doubleclick.net", "google-ads"))
        val (c1, l1) = LearnRules.applyHits(emptyList(), emptyList(), hit, "com.a", 1, "dex", 100, false)
        val (c2, l2) = LearnRules.applyHits(c1, l1, hit, "com.b", 1, "dex", 200, false)
        assertTrue(c2.all { it.state == LearnCandidate.STATE_CONFIRMED })
        assertTrue(l2.isEmpty())
    }

    @Test
    fun `DeepLast 编解码往返`() {
        val v = DeepLast(1766700000, "com.demo.app", 4, "ok")
        assertEquals(v, LearnRules.decodeDeepLast(LearnRules.encodeDeepLast(v)))
        assertEquals(DeepLast(), LearnRules.decodeDeepLast("broken"))
    }

    @Test
    fun `配置默认值对齐模块（deep 开 自动入库开）`() {
        val c = LearnConfig()
        assertTrue(c.deep)
        assertTrue(c.autoApply)
        assertTrue(c.learnEnabled)
        assertFalse(c.autoImport.not())
    }
}
