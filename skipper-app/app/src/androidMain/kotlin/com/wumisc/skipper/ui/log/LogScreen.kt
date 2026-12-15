package com.wumisc.skipper.ui.log

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wumisc.skipper.data.SkipHit
import com.wumisc.skipper.ui.components.CardTitle
import com.wumisc.skipper.ui.components.EmptyHint
import com.wumisc.skipper.ui.components.HairLine
import com.wumisc.skipper.ui.components.Label
import com.wumisc.skipper.ui.components.SkipperCard
import com.wumisc.skipper.ui.components.onSurfaceColor
import com.wumisc.skipper.ui.components.secondaryTextColor
import com.wumisc.skipper.ui.theme.Gold
import com.wumisc.skipper.util.dayLabel
import com.wumisc.skipper.util.formatClock
import com.wumisc.skipper.util.friendlyName
import com.wumisc.skipper.util.isToday
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun LogScreen(
    hits: List<SkipHit>,
    onClear: () -> Unit,
    onExport: () -> Unit,
) {
    // 以前是 Column + verticalScroll，一进页面就把最多 300 张卡全部组合出来；
    // 这里改成 LazyColumn，只组合屏幕内的行，滚动时不再做整表测量。
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 28.dp),
    ) {
        item(key = "header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("记录", style = MiuixTheme.textStyles.title1, color = onSurfaceColor(), fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text("只记成功点掉的那一下", style = MiuixTheme.textStyles.footnote2, color = secondaryTextColor())
                }
                if (hits.isNotEmpty()) {
                    Box(Modifier.clickable(onClick = onClear).padding(8.dp)) {
                        Text("清空", style = MiuixTheme.textStyles.footnote1, color = Gold)
                    }
                }
            }
        }

        item(key = "observation") {
            Spacer(Modifier.height(14.dp))
            ObservationCard(hits = hits, onExport = onExport)
        }

        item(key = "summary") {
            Spacer(Modifier.height(14.dp))
            SkipperCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("共 ${hits.size} 次", style = MiuixTheme.textStyles.body1, color = onSurfaceColor())
                        Spacer(Modifier.height(2.dp))
                        Label("今天 ${hits.count { isToday(it.at) }} 次")
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        if (hits.isEmpty()) {
            item(key = "empty") {
                SkipperCard { EmptyHint("还没有记录。\n开屏广告出现时，点掉就会记在这里。") }
            }
        } else {
            itemsIndexed(
                items = hits,
                key = { index, hit -> "${hit.at}-$index" },
            ) { index, hit ->
                val day = dayLabel(hit.at)
                val prevDay = if (index == 0) "" else dayLabel(hits[index - 1].at)
                Column {
                    if (day != prevDay) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            day,
                            style = MiuixTheme.textStyles.footnote2,
                            color = secondaryTextColor(),
                            modifier = Modifier.padding(start = 6.dp, top = 6.dp, bottom = 6.dp),
                        )
                    }
                    HitRow(hit)
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun HitRow(hit: SkipHit) {
    SkipperCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(friendlyName(hit.pkg), style = MiuixTheme.textStyles.body1, color = onSurfaceColor(), fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(8.dp))
                    Text(hit.ruleId.substringBefore('.'), style = MiuixTheme.textStyles.footnote2, color = secondaryTextColor())
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    "点掉了「${hit.text}」 · 置信度 ${(hit.score * 100).toInt()}%",
                    style = MiuixTheme.textStyles.footnote2,
                    color = secondaryTextColor(),
                )
            }
            Text(formatClock(hit.at), style = MiuixTheme.textStyles.footnote1, color = onSurfaceColor())
        }
    }
}

/**
 * 观测卡：把「点掉了哪些 App 的广告」按包聚合。
 * 这不是花活——它就是规则库和 hosts 学习的原料，而且只在本机。
 */
@Composable
private fun ObservationCard(hits: List<SkipHit>, onExport: () -> Unit) {
    // 聚合只在记录变化时算一次，滚动/点击引起的重组不再遍历 300 条。
    val byPkg = remember(hits) {
        hits.groupBy { it.pkg }.mapValues { it.value.size }.toList().sortedByDescending { it.second }
    }
    val today = remember(hits) { hits.count { isToday(it.at) } }
    SkipperCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardTitle("观测")
            Spacer(Modifier.weight(1f))
            Box(Modifier.clickable(onClick = onExport).padding(6.dp)) {
                Text("复制数据", style = MiuixTheme.textStyles.footnote2, color = Gold)
            }
        }
        Spacer(Modifier.height(6.dp))
        Label("共 ${hits.size} 次 · ${byPkg.size} 个 App · 今日 $today 次")
        if (byPkg.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            HairLine()
            byPkg.take(5).forEach { (pkg, count) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(friendlyName(pkg), style = MiuixTheme.textStyles.body2, color = onSurfaceColor(), modifier = Modifier.weight(1f))
                    Text("$count 次", style = MiuixTheme.textStyles.footnote2, color = secondaryTextColor())
                }
            }
            HairLine()
        }
        Spacer(Modifier.height(8.dp))
        Label("数据只在本机：用来补规则、给 hosts 学习器当证据，不上传。")
    }
}