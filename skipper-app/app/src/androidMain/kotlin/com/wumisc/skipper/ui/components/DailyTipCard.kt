package com.wumisc.skipper.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wumisc.skipper.ui.theme.Gold
import com.wumisc.skipper.util.DailyTip
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 首页「温馨提示」卡：一天一条，跨过本地零点自动换下一句。
 * 只在这张卡内部计时，不影响首页其它内容的刷新节奏。
 */
@Composable
fun DailyTipCard() {
    var date by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = LocalDateTime.now()
            val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay()
            val waitMs = Duration.between(now, nextMidnight).toMillis().coerceIn(1_000L, 6 * 60 * 60 * 1000L)
            delay(waitMs)
            date = LocalDate.now()
        }
    }
    val tip = remember(date) { DailyTip.today(date) }
    SkipperCard {
        CardTitle("温馨提示", trailing = {
            Text("每日一句", style = MiuixTheme.textStyles.footnote2, color = Gold)
        })
        Spacer(Modifier.height(8.dp))
        Text(
            text = tip,
            style = MiuixTheme.textStyles.body1,
            color = onSurfaceColor(),
        )
    }
}
