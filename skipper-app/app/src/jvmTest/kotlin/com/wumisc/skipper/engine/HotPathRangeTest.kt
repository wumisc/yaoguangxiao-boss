package com.wumisc.skipper.engine

import com.wumisc.skipper.learn.SdkCatalog
import com.wumisc.skipper.learn.SdkEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2.0 热路径优化回归：文字清洗 / viewId / 通用文案 / 安全名单 / SDK 前缀匹配
 * 全部改成零分配或低分配写法，行为必须和旧实现逐条一致。
 */
class HotPathRangeTest {

    // ---------- Labels.normalize ----------

    @Test
    fun `干净文字原样返回同一个实例`() {
        val raw = "跳过"
        assertTrue(raw === Labels.normalize(raw))
        val raw2 = "关闭广告5s"
        assertTrue(raw2 === Labels.normalize(raw2))
    }

    @Test
    fun `首尾空白与装饰符号仍然被裁掉`() {
        assertEquals("跳过", Labels.normalize("  跳过  "))
        assertEquals("跳过", Labels.normalize("跳过｜"))
        assertEquals("跳过", Labels.normalize(">跳过»"))
        assertEquals("跳过", Labels.normalize("·跳过、"))
        assertEquals("跳过广告", Labels.normalize(" 跳过广告 "))
        assertEquals("", Labels.normalize("｜"))
    }

    @Test
    fun `内部空白和装饰不误伤`() {
        assertEquals("跳过 5", Labels.normalize("跳过 5"))
        assertEquals("跳过 5", Labels.normalize(" 跳过 5 "))
        assertEquals("跳过|广告", Labels.normalize("跳过|广告"))
    }

    @Test
    fun `NBSP 与零宽空格被洗掉`() {
        assertEquals("跳过", Labels.normalize("跳过\u00A0"))
        assertEquals("跳 过", Labels.normalize("跳\u00A0过"))
        assertEquals("跳过", Labels.normalize("跳\u200B过"))
        assertEquals("跳过5", Labels.normalize("\u200B跳过5\u00A0"))
    }

    // ---------- Labels.viewId ----------

    @Test
    fun `viewId 取冒号后名字并去空白`() {
        assertEquals("", Labels.viewId(null))
        assertEquals("", Labels.viewId(""))
        assertEquals("skip_btn", Labels.viewId("com.demo.app:id/skip_btn"))
        assertEquals("skip_btn", Labels.viewId("com.demo.app:id/ skip_btn "))
        assertEquals("abc", Labels.viewId("abc"))
        assertEquals("abc", Labels.viewId("  abc  "))
        assertEquals("", Labels.viewId("   "))
        val raw = "pkg:id/close"
        assertEquals("close", Labels.viewId(raw))
    }

    // ---------- NodeFeatures.generic ----------

    @Test
    fun `通用文案任何大小写都不许命中`() {
        val pkg = "com.example.news"
        val win = WindowSnapshot(pkg = pkg, width = 1080, height = 2400)
        for (txt in listOf("关闭", "取消", "返回", "close", "CLOSE", "Cancel", "BACK")) {
            val node = UiNode(id = 1, text = txt, bounds = Box(880, 160, 1010, 240), clickable = true, depth = 3)
            assertTrue("应判通用文案：$txt", NodeFeatures(node).generic)
            assertEquals(0f, Scoring.score(node, BuiltinRules.general, win))
        }
        val skip = UiNode(id = 1, text = "跳过", bounds = Box(880, 160, 1010, 240), clickable = true, depth = 3)
        assertFalse(NodeFeatures(skip).generic)
        val closeAd = skip.copy(text = " 关闭广告 ")
        assertEquals("关闭广告", Labels.normalize(closeAd.label))
        assertFalse(NodeFeatures(closeAd).generic)
    }

    @Test
    fun `带零宽空格的跳过仍能命中规则`() {
        val node = UiNode(id = 1, text = "跳\u200B过", bounds = Box(880, 160, 1010, 240), clickable = true, depth = 3)
        val f = NodeFeatures(node)
        assertEquals("跳过", f.label)
        assertTrue(Scoring.score(f, BuiltinRules.general, WindowSnapshot(pkg = "com.example.news", width = 1080, height = 2400)) > 0f)
    }

    // ---------- Safety ----------

    @Test
    fun `安全名单边界与旧实现一致`() {
        assertTrue(Safety.isBlocked("com.android.settings"))
        assertTrue(Safety.isBlocked("com.android.settings.foo"))
        assertTrue(Safety.isBlocked("com.android.settings."))
        assertFalse(Safety.isBlocked("com.android.settingsx"))
        assertTrue(Safety.isBlocked("com.android.systemui"))
        assertTrue(Safety.isBlocked("com.icbc.mobile"))
        assertTrue(Safety.isBlocked("com.unionpay"))
        assertTrue(Safety.isBlocked("com.MyBank.App"))
        assertFalse(Safety.isBlocked("com.example.news"))
        assertTrue(Safety.isBlocked(""))
    }

    @Test
    fun `用户黑名单按包边界匹配`() {
        val denied = listOf(" com.coolapk.market ", "", "com.foo")
        assertTrue(Safety.isDenied("com.coolapk.market", denied))
        assertTrue(Safety.isDenied("com.foo", denied))
        assertTrue(Safety.isDenied("com.foo.bar", denied))
        assertFalse(Safety.isDenied("com.foobar", denied))
        assertFalse(Safety.isDenied("com.foo.bar", emptyList()))
    }

    // ---------- SdkCatalog ----------

    @Test
    fun `SDK 前缀匹配边界不变且 matchInto 与 matchAll 等价`() {
        val c = SdkCatalog(
            listOf(
                SdkEntry("com.bytedance.sdk.openadsdk", "pangle", "pangolin-sdk-toutiao.com"),
                SdkEntry("com.example.ad", "demo", "demo-ads.example.com"),
            ),
        )
        assertEquals(1, c.match("com.bytedance.sdk.openadsdk").size)
        assertEquals(1, c.match("com.bytedance.sdk.openadsdk:id/ad_container").size)
        assertTrue(c.match("com.bytedance.sdk.openadsdkX").isEmpty())
        assertEquals(1, c.match("com.bytedance.sdk.openadsdk.x").size)
        assertTrue(c.match("COM.bytedance.sdk.openadsdk").isEmpty())
        assertTrue(c.match("").isEmpty())
        assertTrue(c.match("   ").isEmpty())

        val names = listOf(
            "com.example.ad.AdView",
            "com.example.ad:style/foo",
            "com.example.ad.AdView",
            "com.bytedance.sdk.openadsdk.TTAdSdk",
        )
        val a = c.matchAll(names)
        val out = LinkedHashMap<String, SdkEntry>()
        for (n in names) c.matchInto(n, out)
        assertEquals(a, out.values.toList())
        assertEquals(2, a.size)
    }
}
