package com.wumisc.skipper.ui.learn

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wumisc.skipper.learn.LearnCandidate
import com.wumisc.skipper.learn.LearnUiState
import com.wumisc.skipper.learn.LearnedDomain
import com.wumisc.skipper.ui.components.CardTitle
import com.wumisc.skipper.ui.components.EmptyHint
import com.wumisc.skipper.ui.components.HairLine
import com.wumisc.skipper.ui.components.SettingRow
import com.wumisc.skipper.ui.components.SkipperCard
import com.wumisc.skipper.ui.components.onSurfaceColor
import com.wumisc.skipper.ui.components.secondaryTextColor
import com.wumisc.skipper.ui.theme.Gold
import com.wumisc.skipper.ui.theme.Safe
import com.wumisc.skipper.util.formatClock
import com.wumisc.skipper.util.friendlyName
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 姚广孝学习：只展示 App 自己的学习结果和模块回写状态。
 * 不提供“写入 hosts”按钮——那是模块 WebUI 的职责。
 */
@Composable
fun LearnCenterScreen(
    state: LearnUiState,
    onBack: () -> Unit,
    onLearnNow: () -> Boolean,
    onConfirm: (LearnCandidate) -> Unit,
    onIgnore: (LearnCandidate) -> Unit,
    onRemoveLearned: (LearnedDomain) -> Unit,
    onSetProbe: (Boolean) -> Unit,
    onSetAutoImport: (Boolean) -> Unit,
    onSetDeep: (Boolean) -> Unit,
    onSetLearnEnabled: (Boolean) -> Unit,
    onSetDiag: (Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    val candidateCount = remember(state.candidates) {
        state.candidates.count { it.state == LearnCandidate.STATE_CANDIDATE }
    }

    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp),
    ) {
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "← 返回",
                style = MiuixTheme.textStyles.footnote1,
                color = Gold,
                modifier = Modifier.clickable(onClick = onBack).padding(vertical = 8.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                "刷新",
                style = MiuixTheme.textStyles.footnote1,
                color = secondaryTextColor(),
                modifier = Modifier.clickable(onClick = onRefresh).padding(vertical = 8.dp),
            )
        }
        Text("姚广孝学习", style = MiuixTheme.textStyles.title1, color = onSurfaceColor(), fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            if (state.config.learnEnabled) {
                "只读类名/清单/APK 字符串，不读正文、不联网。命中两次或跨 App 才确认。"
            } else {
                "总开关已关：探针、手动学习和模块导入都暂停，已有规则不受影响。"
            },
            style = MiuixTheme.textStyles.footnote2,
            color = if (state.config.learnEnabled) secondaryTextColor() else Gold,
        )

        Spacer(Modifier.height(12.dp))
        SkipperCard {
            CardTitle("总开关")
            Spacer(Modifier.height(2.dp))
            SettingRow(
                title = "姚广孝学习",
                subtitle = "关掉后不再探针/手动学习，模块也不导入新域名；已有规则仍生效",
                trailing = { Switch(checked = state.config.learnEnabled, onCheckedChange = onSetLearnEnabled) },
            )
            HairLine()
            SettingRow(
                title = "姚广孝诊断",
                subtitle = "关掉后不统计事件/节点/未命中原因，诊断卡只显示关闭状态",
                trailing = { Switch(checked = state.config.diag, onCheckedChange = onSetDiag) },
            )
        }

        Spacer(Modifier.height(12.dp))
        SkipperCard {
            CardTitle("模块联动")
            Spacer(Modifier.height(8.dp))
            val m = state.module
            if (m.moduleVersion.isBlank()) {
                Text("模块尚未导入过。装好模块并重启一次，这里会显示结果。", style = MiuixTheme.textStyles.footnote1, color = secondaryTextColor())
            } else {
                Text(
                    "模块 ${m.moduleVersion} · 已导入 ${m.totalLearned} 条",
                    style = MiuixTheme.textStyles.body1,
                    color = onSurfaceColor(),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "规则 ${m.rules} 条 · ${if (m.mounted) "hosts 已挂载" else "hosts 未挂载"}" +
                        " · 自动应用 ${if (m.autoApply) "开" else "关"}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = secondaryTextColor(),
                )
                if (m.lastImportAt > 0) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "上次成功导入 ${formatClock(m.lastImportAt * 1000)}",
                        style = MiuixTheme.textStyles.footnote2,
                        color = secondaryTextColor(),
                    )
                }
                if (!m.ok) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "上次同步失败：${m.error.ifBlank { "模块未回写原因" }}" +
                            if (m.lastAttemptAt > 0) " · ${formatClock(m.lastAttemptAt * 1000)}" else "",
                        style = MiuixTheme.textStyles.footnote2,
                        color = com.wumisc.skipper.ui.theme.Danger,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        SkipperCard {
            CardTitle("探针")
            Spacer(Modifier.height(2.dp))
            SettingRow(
                title = "智能探针",
                subtitle = "窗口变化时看类名和 viewId；不扫 APK",
                trailing = { Switch(checked = state.config.probe, onCheckedChange = onSetProbe) },
            )
            HairLine()
            SettingRow(
                title = "自动交给模块",
                subtitle = "确认的域名写进 learned.tsv；模块后台自动并入规则",
                trailing = { Switch(checked = state.config.autoImport, onCheckedChange = onSetAutoImport) },
            )
            HairLine()
            SettingRow(
                title = "深度补扫",
                subtitle = "充电 + 熄屏 + 空闲时后台扫队列 APK 字符串；每天最多 1 个",
                trailing = { Switch(checked = state.config.deep, onCheckedChange = onSetDeep) },
            )
        }

        Spacer(Modifier.height(12.dp))
        SkipperCard {
            CardTitle("当前状态")
            Spacer(Modifier.height(8.dp))
            Text(
                "候选 $candidateCount · 已学 ${state.learned.size} · 队列 ${state.queue.size}",
                style = MiuixTheme.textStyles.body1,
                color = onSurfaceColor(),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "电量 ${state.battery}% · 温度档 ${state.thermal}" +
                    if (state.lastLearnAt > 0) " · 上次学习 ${formatClock(state.lastLearnAt * 1000)}" else "",
                style = MiuixTheme.textStyles.footnote2,
                color = secondaryTextColor(),
            )
            if (state.deepAt > 0) {
                Spacer(Modifier.height(2.dp))
                Text(
                    "深度补扫 ${friendlyName(state.deepPkg)} · ${deepResultLabel(state.deepResult)}" +
                        " · 标注 ${state.deepHits} 条 · ${formatClock(state.deepAt * 1000)}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = secondaryTextColor(),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("学习当前 App", primary = true, enabled = state.config.learnEnabled) {
                    if (!state.config.learnEnabled) {
                        Toast.makeText(context, "姚广孝学习总开关已关，先去打开", Toast.LENGTH_SHORT).show()
                        return@ActionButton
                    }
                    val target = state.currentPkg.ifBlank { "先打开目标 App 再回来" }
                    val ok = onLearnNow()
                    Toast.makeText(
                        context,
                        if (ok) "已开始学习 ${friendlyName(target)}" else "先打开目标 App，再回来点学习",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                ActionButton("仅刷新状态") { onRefresh() }
            }
            if (state.currentPkg.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text("最近外部前台包：${state.currentPkg}", style = MiuixTheme.textStyles.footnote2, color = secondaryTextColor())
            }
        }

        Spacer(Modifier.height(12.dp))
        SkipperCard {
            CardTitle("候选", trailing = {
                Text(
                    "命中 2 次自动确认",
                    style = MiuixTheme.textStyles.footnote2,
                    color = secondaryTextColor(),
                )
            })
            Spacer(Modifier.height(6.dp))
            val visible = remember(state.candidates) {
                state.candidates.filter { it.state != LearnCandidate.STATE_IGNORED }.take(40)
            }
            // 「是否已学」用哈希集合查，避免 40 行 × 最多 2000 条已学记录每次重组都做一遍 O(n) 扫描。
            val learnedKeys = remember(state.learned) {
                HashSet<String>(state.learned.size * 2).apply {
                    state.learned.forEach { add(it.domain + "\u0000" + it.pkg) }
                }
            }
            if (visible.isEmpty()) {
                EmptyHint("还没有候选。打开一个带广告 SDK 的 App，再回来刷新。")
            } else {
                visible.forEachIndexed { index, c ->
                    if (index > 0) HairLine()
                    CandidateRow(
                        c = c,
                        learned = (c.domain + "\u0000" + c.pkg) in learnedKeys,
                        onConfirm = { onConfirm(c) },
                        onIgnore = { onIgnore(c) },
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        SkipperCard {
            CardTitle("已学域名")
            Spacer(Modifier.height(6.dp))
            if (state.learned.isEmpty()) {
                EmptyHint("确认后的域名会出现在这里，并写进 learned.tsv。")
            } else {
                val visibleLearned = remember(state.learned) { state.learned.take(60) }
                visibleLearned.forEachIndexed { index, item ->
                    if (index > 0) HairLine()
                    LearnedRow(item = item, onRemove = { onRemoveLearned(item) })
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        Text(
            "说明：学习结果只写 App 私有目录。模块导入前还会过保护域、白名单、通配和裸域名；确认后的域名由模块后台自动并入 learned.txt 并重建 hosts（ygb learn-auto-off 可关）。",
            style = MiuixTheme.textStyles.footnote2,
            color = secondaryTextColor(),
        )
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun CandidateRow(
    c: LearnCandidate,
    learned: Boolean,
    onConfirm: () -> Unit,
    onIgnore: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(c.domain, style = MiuixTheme.textStyles.body1, color = onSurfaceColor())
            Spacer(Modifier.height(2.dp))
            Text(
                "${sdkLabel(c.sdk)} · ${friendlyName(c.pkg)} · 命中 ${c.count}/2 · ${sourceLabel(c.source)}",
                style = MiuixTheme.textStyles.footnote2,
                color = secondaryTextColor(),
            )
        }
        if (learned) {
            Text("已学", style = MiuixTheme.textStyles.footnote2, color = Safe)
        } else {
            SmallButton("确认", Gold, onConfirm)
        }
        Spacer(Modifier.width(6.dp))
        SmallButton("忽略", secondaryTextColor(), onIgnore)
    }
}

@Composable
private fun LearnedRow(item: LearnedDomain, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.domain, style = MiuixTheme.textStyles.body1, color = onSurfaceColor())
            Spacer(Modifier.height(2.dp))
            Text(
                "${sdkLabel(item.sdk)} · ${friendlyName(item.pkg)} · ${sourceLabel(item.source)}",
                style = MiuixTheme.textStyles.footnote2,
                color = secondaryTextColor(),
            )
        }
        SmallButton("移出", secondaryTextColor(), onRemove)
    }
}

@Composable
private fun SmallButton(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Box(
        Modifier
            .clickable(onClick = onClick)
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, style = MiuixTheme.textStyles.footnote2, color = color)
    }
}

@Composable
private fun ActionButton(label: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val color = if (primary && enabled) Gold else secondaryTextColor()
    Box(
        Modifier
            .clickable(enabled = enabled, onClick = onClick)
            .background(color.copy(alpha = if (primary && enabled) 0.16f else 0.08f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(
            label,
            style = MiuixTheme.textStyles.footnote1,
            color = color.copy(alpha = if (enabled) 1f else 0.45f),
            fontWeight = if (primary && enabled) FontWeight.Medium else FontWeight.Normal,
        )
    }
}


/** 学习来源的用户可读标注。 */
private fun sourceLabel(source: String): String = when (source) {
    "ui" -> "界面探针"
    "manifest" -> "清单探针"
    "dex" -> "深度补扫"
    "manual" -> "手动确认"
    else -> source.ifBlank { "未知" }
}

/** 广告 SDK 的中文标注（保留原 SDK 名，方便对照 sdk_domains.tsv）。 */
private fun sdkLabel(sdk: String): String {
    val name = when (sdk) {
        "pangle" -> "穿山甲"
        "google-ads", "admob" -> "Google Ads"
        "tencent-ads" -> "优量汇"
        "alibaba-ads" -> "阿里妈妈"
        "kuaishou-ads" -> "快手联盟"
        "applovin" -> "AppLovin"
        "unity-ads" -> "Unity Ads"
        "ironsource" -> "ironSource"
        "vungle" -> "Vungle"
        "mintegral" -> "Mintegral"
        "mbridge" -> "Mintegral Bridge"
        "sigmob" -> "Sigmob"
        "umeng" -> "友盟"
        "appsflyer" -> "AppsFlyer"
        "adjust" -> "Adjust"
        "amazon-ads" -> "Amazon Ads"
        "huawei-ads" -> "华为广告"
        "meta" -> "Meta"
        "chartboost" -> "Chartboost"
        "tapjoy" -> "Tapjoy"
        "inmobi" -> "InMobi"
        "adcolony" -> "AdColony"
        else -> ""
    }
    return when {
        name.isEmpty() -> sdk.ifBlank { "未知 SDK" }
        name.equals(sdk, ignoreCase = true) -> name
        else -> "$name（$sdk）"
    }
}

private fun deepResultLabel(result: String): String = when (result) {
    "ok" -> "完成"
    "partial" -> "达到预算上限"
    "thermal" -> "温度高已暂停"
    "no-apk" -> "读不到 APK"
    else -> result.ifBlank { "未开始" }
}
