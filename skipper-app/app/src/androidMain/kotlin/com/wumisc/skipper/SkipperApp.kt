package com.wumisc.skipper

import android.app.Application
import android.content.Context
import com.wumisc.skipper.data.DebugLog
import com.wumisc.skipper.data.HitStore
import com.wumisc.skipper.data.ImportedCodec
import com.wumisc.skipper.data.SuggestStore
import com.wumisc.skipper.data.RuleStore
import com.wumisc.skipper.data.RuntimeStatsStore
import com.wumisc.skipper.data.SettingsStore
import com.wumisc.skipper.data.LearnStore
import com.wumisc.skipper.learn.LearnCoordinator
import java.io.File

/**
 * 整个进程只有这一份图：Activity 和 Service 拿到的是同一组对象。
 * 这就是「前端和后端是一体」的物理基础——不是靠广播传话，而是共用同一份状态。
 */
class AppGraph(context: Context) {
    private val prefs = context.getSharedPreferences("skipper", Context.MODE_PRIVATE)

    val settings = SettingsStore(prefs)
    val rules = RuleStore(prefs, importedRules(context))
    val hits = HitStore(File(context.filesDir, "hits.log"))
    val debug = DebugLog()
    val stats = RuntimeStatsStore()
    val suggest = SuggestStore(File(context.filesDir, "suggest.log"))
    val learn = LearnCoordinator(context, LearnStore(context))

    private companion object {
        /** 读 assets 里的专项包。文件不存在/写坏了就直接返回空——绝不因为一份规则坏了让 App 起不来。 */
        fun importedRules(context: Context): List<com.wumisc.skipper.engine.SkipRule> =
            listOf("rules/imported.tsv", "rules/linarm.tsv").flatMap { name ->
                runCatching {
                    ImportedCodec.decode(context.assets.open(name).bufferedReader().use { it.readText() })
                }.getOrElse { emptyList() }
            }
    }
}

class SkipperApp : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        // :learner 只跑 JobScheduler 的深度补扫（由 LearnJobService 驱动），
        // 不初始化主进程那套存储/FileObserver/心跳；扫完进程随系统回收，最省电。
        if (Application.getProcessName().orEmpty().endsWith(":learner")) return
        // FileObserver 只在 App 进程存在时工作；不额外拉起进程、不常驻轮询。
        graph.learn.start()
    }
}

val Context.graph: AppGraph
    get() = (applicationContext as SkipperApp).graph
