package com.wumisc.skipper.engine

/**
 * 红线：这些界面上的「跳过」一律不碰。
 * 宁可漏跳一百次，也不在一个支付页面上点错一下。
 */
object Safety {
    private val blockedPrefixes = listOf(
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.android.settings",
        "com.android.settings.",
        "com.android.keychain",
        "com.google.android.packageinstaller",
        "com.android.providers.settings",
        "com.android.inputmethod",
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.cellbroadcast",
        "com.android.emergency",
        "com.android.documentsui",
        "com.android.mms",
        "com.android.contacts",
    )

    /** 命中这些词的包名，整体拉黑（金融 / 支付 / 政务 / 医疗关键页面）。 */
    private val blockedKeywords = listOf(
        "bank", "pay", "alipay", "wallet", "unionpay", "ccb", "icbc", "boc.", "cmb",
        "gov", "government", "police", "tax", "social.security", "ehr", "hospital",
        "insur", "securit", "fund", "exchange", "credit", "loan", "mortgage",
        "wallet", "cashier", "checkout", "payment",
    )

    /** 容易被误判成跳过按钮的词，任何规则都要排除。 */
    val dangerTextRegexes = listOf(
        "^\\s*跳过.*?(?:登录|注册|绑定|授权|支付|开通|充值|下载|安装|领取|预约|实名).*$",
    )

    /** 用户自定义的排除名单：命中就当作黑名单，连用户规则也不生效。 */
    fun isDenied(pkg: String, denied: List<String>): Boolean {
        if (denied.isEmpty()) return false
        for (i in denied.indices) {
            val raw = denied[i]
            if (raw.isBlank()) continue
            val d = raw.trim()
            if (pkg == d) return true
            if (pkg.length > d.length && pkg.startsWith(d) && pkg[d.length] == '.') return true
        }
        return false
    }

    /** 每个无障碍事件都会调：不再拼接 `"$it."`、也不再复制一份小写包名。 */
    fun isBlocked(pkg: String): Boolean {
        if (pkg.isBlank()) return true
        for (i in blockedPrefixes.indices) {
            val p = blockedPrefixes[i]
            if (pkg == p) return true
            if (pkg.length > p.length && pkg.startsWith(p) && pkg[p.length] == '.') return true
        }
        for (i in blockedKeywords.indices) {
            if (pkg.contains(blockedKeywords[i], ignoreCase = true)) return true
        }
        return false
    }
}
