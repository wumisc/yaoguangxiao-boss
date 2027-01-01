package com.wumisc.skipper.engine

/**
 * 打分器。分数由四件事累加，每一件都可解释：
 *  - 文字像不像跳过（0.62，权重最高，因为它是唯一语义依据）
 *  - 位置在不在顶部（0.10，开屏广告的跳过都在上半屏）
 *  - 尺寸小不小（0.10，跳过按钮不会是一整块）
 *  - 点不点得动（0.12 自身可点 / 0.06 靠祖先）
 */
/** 真机文字常常夹着零宽空格、竖线、箭头，先洗干净再匹配，避免「跳过｜」这种漏网。 */
internal object Labels {
    private val trash = charArrayOf('|', '｜', '›', '>', '»', '·', '、', '，', ',', ' ', '\u00A0', '\u200B')

    /** 控件的 viewIdResourceName 长成 `包名:id/名字`，只留名字这一段来匹配。 */
    fun viewId(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val idx = raw.indexOf(":id/")
        var start = if (idx >= 0) idx + 4 else 0
        var end = raw.length
        while (start < end && raw[start].isWhitespace()) start++
        while (end > start && raw[end - 1].isWhitespace()) end--
        if (start >= end) return ""
        if (start == 0 && end == raw.length) return raw
        return raw.substring(start, end)
    }

    /**
     * 去掉 NBSP、零宽空格和首尾装饰符号。
     * v2.0：真机上绝大多数按钮文字本来就干净（「跳过」「关闭广告」），
     * 先扫一遍判断有没有要洗的东西，干净就直接返回原串，不再每一步 replace/trim 都新建字符串。
     */
    fun normalize(raw: String): String {
        val n = raw.length
        if (n == 0) return raw
        var dirty = isEdgeDirty(raw[0]) || isEdgeDirty(raw[n - 1])
        if (!dirty) {
            var i = 0
            while (i < n) {
                val c = raw[i]
                if (c == '\u00A0' || c == '\u200B') { dirty = true; break }
                i++
            }
        }
        if (!dirty) return raw
        return raw
            .replace('\u00A0', ' ')
            .replace("\u200B", "")
            .trim()
            .trim(*trash)
            .trim()
    }

    private fun isEdgeDirty(c: Char): Boolean {
        if (c.isWhitespace()) return true
        var i = 0
        while (i < trash.size) {
            if (trash[i] == c) return true
            i++
        }
        return false
    }
}

/**
 * 一次事件里每个节点只做一次文字清洗和字段读取。
 * 之前 Scoring 被每条规则调用一次，同一个节点的 normalize / viewId 会被重复算很多遍。
 * v2.0：不再为每个节点复制一份 label.lowercase()；通用文案直接忽略大小写比较。
 */
internal class NodeFeatures(val node: UiNode) {
    val label: String = Labels.normalize(node.label)
    val viewId: String = Labels.viewId(node.viewId)
    val width: Int = node.bounds.width
    val height: Int = node.bounds.height
    val centerY: Int = node.bounds.centerY
    val generic: Boolean = isGeneric(label)

    private companion object {
        /** 这些词是普通弹窗/编辑器/返回键的通用文案，点它只会坏事——任何规则都不许命中。 */
        val genericLabels = arrayOf("关闭", "取消", "返回", "close", "cancel", "back")
        fun isGeneric(label: String): Boolean {
            if (label.isEmpty() || label.length > 6) return false
            var i = 0
            while (i < genericLabels.size) {
                if (label.equals(genericLabels[i], ignoreCase = true)) return true
                i++
            }
            return false
        }
    }
}

internal object Scoring {

    /** 规则是有限集合，正则只编译一次；否则每个节点 × 每条规则都 new Regex，量大时会明显卡主线程。 */
    private val regexCache = HashMap<String, Regex>()

    private fun regex(pattern: String): Regex = regexCache.getOrPut(pattern) { Regex(pattern) }

    private const val TEXT = 0.62f
    private const val VIEW_ID = 0.56f
    private const val TOP = 0.10f
    private const val SIZE = 0.10f
    private const val CLICK_SELF = 0.12f
    private const val CLICK_ANCESTOR = 0.06f

    /** 保留单节点入口，供靶场直接调用；同一事件内应优先用预计算好的 NodeFeatures。 */
    fun score(node: UiNode, rule: SkipRule, window: WindowSnapshot): Float =
        score(NodeFeatures(node), rule, window)

    fun score(f: NodeFeatures, rule: SkipRule, window: WindowSnapshot): Float {
        if (f.generic) return 0f
        // 危险词先拦：就算是 id 命中了，文字写着「登录/支付」也绝不点。
        if (f.label.isNotEmpty() && rule.excludeTextPatterns.any { p -> f.label.matches(regex(p)) }) return 0f

        val textHit = f.label.isNotEmpty() && rule.textPatterns.any { p -> f.label.matches(regex(p)) }
        val idHit = f.viewId.isNotEmpty() && rule.viewIdPatterns.any { p -> f.viewId.matches(regex(p)) }
        if (!textHit && !idHit) return 0f

        if (!f.node.clickable && !f.node.clickableAncestor) return 0f
        if (f.width <= 0 || f.height <= 0) return 0f

        if (f.centerY > window.height * rule.maxTopRatio) return 0f
        if (f.width > window.width * rule.maxWidthRatio) return 0f
        if (f.height > window.height * rule.maxHeightRatio) return 0f
        if (f.width < window.width * 0.04f) return 0f

        var total = (if (textHit) TEXT else VIEW_ID) + TOP + SIZE
        total += if (f.node.clickable) CLICK_SELF else CLICK_ANCESTOR
        return (total * rule.weight).coerceAtMost(1f)
    }
}
