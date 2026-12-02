package com.wumisc.skipper.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings as AndroidSettings
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.wumisc.skipper.data.Settings
import com.wumisc.skipper.data.SkipHit
import com.wumisc.skipper.engine.RulePack
import com.wumisc.skipper.graph
import com.wumisc.skipper.ui.home.HomeScreen
import com.wumisc.skipper.ui.learn.LearnCenterScreen
import com.wumisc.skipper.ui.log.LogScreen
import com.wumisc.skipper.ui.rules.RulesScreen
import com.wumisc.skipper.ui.settings.DebugScreen
import com.wumisc.skipper.ui.settings.SettingsScreen
import com.wumisc.skipper.ui.theme.Gold
import com.wumisc.skipper.util.isThisWeek
import com.wumisc.skipper.util.isToday
import io.github.wumisc.liquidglass.GlassStyle
import io.github.wumisc.liquidglass.LiquidGlassNavBar
import io.github.wumisc.liquidglass.NavItem
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class Tab(val label: String) { HOME("首页"), RULES("规则"), LOG("记录"), SETTINGS("设置") }

private val NAV_ITEMS = listOf(
    NavItem(Icons.Filled.Home, "首页"),
    NavItem(Icons.Filled.List, "规则"),
    NavItem(Icons.Filled.Notifications, "记录"),
    NavItem(Icons.Filled.Settings, "设置"),
)

@Composable
fun AppRoot(versionName: String) {
    val context = LocalContext.current
    val graph = remember { context.graph }
    // 只在这里收集「所有页面都要用」的设置。其余状态放到各自页面里收集，
    // 避免停留在规则页/设置页时，首页的统计、记录、学习状态每秒钟把整棵树重组一遍。
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    var rulesTab by remember { mutableIntStateOf(0) }
    var showDebug by remember { androidx.compose.runtime.mutableStateOf(false) }
    var showLearn by remember { androidx.compose.runtime.mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MiuixTheme.colorScheme.background,
                        MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f),
                    ),
                ),
            )
            .systemBarsPadding(),
    ) {
        val navVisible = !showDebug && !showLearn
        Column(
            Modifier
                .fillMaxSize()
                .padding(bottom = if (navVisible) 96.dp else 0.dp),
        ) {
            Box(Modifier.weight(1f)) {
                if (showDebug) {
                    val debugLines by graph.debug.lines.collectAsStateWithLifecycle()
                    DebugScreen(
                        lines = debugLines,
                        debugOn = settings.debugLog,
                        onCopy = { copyDebug(context, graph.debug.exportText()) },
                        onClear = { graph.debug.clear() },
                        onClose = { showDebug = false },
                    )
                    return@Box
                }
                if (showLearn) {
                    val learn by graph.learn.state.collectAsStateWithLifecycle()
                    LearnCenterScreen(
                        state = learn,
                        onBack = {
                            showLearn = false
                            graph.learn.refresh()
                        },
                        onLearnNow = { graph.learn.learnNow() },
                        onConfirm = { graph.learn.confirm(it) },
                        onIgnore = { graph.learn.ignore(it) },
                        onRemoveLearned = { graph.learn.removeLearned(it) },
                        onSetProbe = { graph.learn.setProbe(it) },
                        onSetAutoImport = { graph.learn.setAutoImport(it) },
                        onSetLearnEnabled = { graph.learn.setLearnEnabled(it) },
                        onSetDiag = { on ->
                            graph.learn.setDiag(on)
                            if (!on) graph.stats.reset()
                        },
                        onRefresh = { graph.learn.refresh() },
                    )
                    return@Box
                }
                when (Tab.entries[tab]) {
                    Tab.HOME -> {
                        val connected by graph.settings.connected.collectAsStateWithLifecycle()
                        val aliveAt by graph.settings.aliveAt.collectAsStateWithLifecycle()
                        val hits by graph.hits.hits.collectAsStateWithLifecycle()
                        val stats by graph.stats.state.collectAsStateWithLifecycle()
                        val learn by graph.learn.state.collectAsStateWithLifecycle()
                        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                        val lifecycleOwner = LocalLifecycleOwner.current
                        LaunchedEffect(lifecycleOwner) {
                            // 只在首页可见（RESUMED）时每 5 秒走一次时钟；退后台或换页立即停。
                            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                                now = System.currentTimeMillis()
                                while (true) {
                                    delay(5_000)
                                    now = System.currentTimeMillis()
                                }
                            }
                        }
                        val alive = now - aliveAt < 25_000
                        HomeScreen(
                        settings = settings,
                        connected = connected,
                        alive = alive,
                        todayCount = hits.count { isToday(it.at) },
                        weekCount = hits.count { isThisWeek(it.at) },
                        totalCount = hits.size,
                        latest = hits.firstOrNull(),
                        stats = stats,
                        learn = learn,
                        onEnabledChange = { on -> graph.settings.edit { it.copy(enabled = on) } },
                        onOpenAccessibility = { openAccessibility(context) },
                        onOpenLearn = { showLearn = true },
                        )
                    }

                    Tab.RULES -> {
                        val userRules by graph.rules.userRules.collectAsStateWithLifecycle()
                        val suggestions by graph.suggest.items.collectAsStateWithLifecycle()
                        RulesScreen(
                        settings = settings,
                        userRules = userRules,
                        importedCount = graph.rules.importedRules.size,
                        denyList = settings.denyPackages.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                        suggestions = suggestions,
                        tab = rulesTab,
                        onTabChange = { rulesTab = it },
                        onTogglePack = { pack, on ->
                            graph.settings.edit {
                                when (pack) {
                                    RulePack.GENERAL -> it.copy(packGeneral = on)
                                    RulePack.VIDEO -> it.copy(packVideo = on)
                                    RulePack.IMPORTED -> it.copy(packImported = on)
                                    RulePack.USER -> it
                                }
                            }
                        },
                        onAddUserRule = {
                            promptAddRule(context) { pkg, text ->
                                graph.rules.addUser(pkg, text)
                            }
                        },
                        onRemoveUserRule = { graph.rules.removeUser(it) },
                        onAddDeny = {
                            promptText(context, "永不跳过", "包名，例如 com.coolapk.market") { pkg ->
                                val cur = graph.settings.state.value.denyPackages.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                                if (pkg.isNotBlank() && pkg !in cur) {
                                    graph.settings.edit { it.copy(denyPackages = (cur + pkg).joinToString(",")) }
                                }
                            }
                        },
                        onRemoveDeny = { pkg ->
                            val cur = graph.settings.state.value.denyPackages.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                            graph.settings.edit { it.copy(denyPackages = cur.filterNot { it == pkg }.joinToString(",")) }
                        },
                        onAddSuggestion = { s ->
                            graph.rules.addUser(s.pkg, s.label)
                            graph.suggest.ignore(s.pkg, s.label)
                        },
                        onIgnoreSuggestion = { s -> graph.suggest.ignore(s.pkg, s.label) },
                        onClearSuggestions = { graph.suggest.clear() },
                        )
                    }

                    Tab.LOG -> {
                        val hits by graph.hits.hits.collectAsStateWithLifecycle()
                        LogScreen(
                        hits = hits,
                        onClear = { graph.hits.clear() },
                        onExport = { copyHits(context, hits) },
                        )
                    }

                    Tab.SETTINGS -> {
                        val learn by graph.learn.state.collectAsStateWithLifecycle()
                        SettingsScreen(
                        settings = settings,
                        versionName = versionName,
                        learnEnabled = learn.config.learnEnabled,
                        diagEnabled = learn.config.diag,
                        onEdit = { block: (Settings) -> Settings -> graph.settings.edit(block) },
                        onSetLearnEnabled = { graph.learn.setLearnEnabled(it) },
                        onSetDiag = { on ->
                            graph.learn.setDiag(on)
                            if (!on) graph.stats.reset()
                        },
                        onClearHistory = { graph.hits.clear() },
                        onOpenAccessibility = { openAccessibility(context) },
                        onOpenDebug = { showDebug = true },
                        )
                    }
                }
            }
        }
        if (navVisible) {
            LiquidGlassNavBar(
                items = NAV_ITEMS,
                selectedIndex = tab,
                onItemSelected = { tab = it },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                style = GlassStyle.Default.copy(
                    height = 66.dp,
                    cornerRadius = 33.dp,
                    horizontalPadding = 24.dp,
                    tint = Color.White.copy(alpha = 0.55f),
                    contentColor = Color(0xFF141416),
                    indicatorColor = Gold.copy(alpha = 0.22f),
                    indicatorCornerRadius = 24.dp,
                ),
                tabContent = { _, item, selected ->
                    Column(
                        modifier = Modifier.fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = if (selected) Gold else Color(0xFF44474A).copy(alpha = 0.62f),
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            item.label,
                            style = MiuixTheme.textStyles.footnote2,
                            color = if (selected) Gold else Color(0xFF44474A).copy(alpha = 0.55f),
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                },
            )
        }
    }
}

private fun copyHits(context: Context, hits: List<com.wumisc.skipper.data.SkipHit>) {
    val head = "time\tpkg\trule\tlabel\tscore"
    val body = hits.joinToString("\n") { h ->
        val t = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(h.at))
        "$t\t${h.pkg}\t${h.ruleId}\t${h.text}\t${h.score}"
    }
    copyDebug(context, "$head\n$body")
}

private fun copyDebug(context: Context, text: String) {
    runCatching {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("skipper-debug", text))
        Toast.makeText(context, "日志已复制到剪贴板（${text.lineSequence().count()} 行）", Toast.LENGTH_SHORT).show()
    }
}

private fun openAccessibility(context: Context) {
    runCatching {
        context.startActivity(
            Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

private fun promptAddRule(context: Context, onAdd: (String, String) -> Unit) {
    val container = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(48, 24, 48, 0)
    }
    val pkgInput = EditText(context).apply {
        hint = "包名，可空（空 = 所有 App）"
        setSingleLine()
    }
    val textInput = EditText(context).apply {
        hint = "按钮上的字，例如：跳过"
        setSingleLine()
    }
    container.addView(pkgInput)
    container.addView(textInput)
    android.app.AlertDialog.Builder(context)
        .setTitle("添加一条规则")
        .setView(container)
        .setPositiveButton("添加") { _, _ -> onAdd(pkgInput.text.toString(), textInput.text.toString()) }
        .setNegativeButton("取消", null)
        .show()
}

private fun promptText(context: Context, title: String, hint: String, onOk: (String) -> Unit) {
    val input = EditText(context).apply {
        this.hint = hint
        setSingleLine()
    }
    val container = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(48, 24, 48, 0)
        addView(input)
    }
    android.app.AlertDialog.Builder(context)
        .setTitle(title)
        .setView(container)
        .setPositiveButton("确定") { _, _ -> onOk(input.text.toString().trim()) }
        .setNegativeButton("取消", null)
        .show()
}
