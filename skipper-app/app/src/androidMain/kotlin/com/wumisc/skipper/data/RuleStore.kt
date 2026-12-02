package com.wumisc.skipper.data

import android.content.SharedPreferences
import com.wumisc.skipper.engine.BuiltinRules
import com.wumisc.skipper.engine.RulePack
import com.wumisc.skipper.engine.SkipRule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class RuleStore(
    private val prefs: SharedPreferences,
    /** 内置的专项包（从公开规则库提炼），随 APK 带在 assets 里。 */
    val importedRules: List<SkipRule> = emptyList(),
) {

    private val _user = MutableStateFlow(RuleCodec.decode(prefs.getString(KEY_USER, null)))
    val userRules: StateFlow<List<SkipRule>> = _user.asStateFlow()

    val builtin: List<SkipRule> = BuiltinRules.all

    private var cachedSettings: Settings? = null
    private var cachedUser: List<SkipRule>? = null
    private var cachedActive: List<SkipRule> = emptyList()

    /**
     * 当前真正喂给引擎的规则集合：用户规则永远最高优先，其次才是分组开关。
     * 无障碍事件很密集，这里按「设置 + 用户规则引用」缓存，避免每条事件都重新
     * filter 三组内置规则并拼新 List。
     */
    @Synchronized
    fun activeRules(settings: Settings): List<SkipRule> {
        val user = _user.value
        if (settings == cachedSettings && user === cachedUser) return cachedActive
        val packs = buildList {
            if (settings.packGeneral) addAll(BuiltinRules.byPack(RulePack.GENERAL))
            if (settings.packVideo) addAll(BuiltinRules.byPack(RulePack.VIDEO))
            if (settings.packImported) addAll(importedRules)
        }
        cachedUser = user
        cachedSettings = settings
        cachedActive = user + packs
        return cachedActive
    }

    fun addUser(packageName: String, text: String): Boolean {
        val rule = RuleCodec.userRule(packageName, text, "user.${System.currentTimeMillis()}") ?: return false
        val next = _user.value + rule
        _user.value = next
        prefs.edit().putString(KEY_USER, RuleCodec.encode(next)).apply()
        return true
    }

    fun removeUser(id: String) {
        val next = _user.value.filterNot { it.id == id }
        _user.value = next
        prefs.edit().putString(KEY_USER, RuleCodec.encode(next)).apply()
    }

    private companion object { const val KEY_USER = "user_rules_v2" }
}
