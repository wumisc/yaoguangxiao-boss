# SKIPPER m22 / 模块 v1.9.7 · 每日温馨提示

日期：2026-12-25　APK `0.4.6-m22`（versionCode 24）　模块 `v1.9.7`（versionCode 10100）
规则、协议、拦截逻辑均不变，只新增一个「温馨提示」每日一句卡片。

## 一、功能

- WebUI 页脚上方新增「温馨提示」玻璃卡（`index.html` 的 `#dailyTip`、`style.css` 的 `.tip-card`）：
  标题「温馨提示」+ 右侧小字「每日一句」+ 背景一枚淡金色引号水印 + 正文一句话。
- APK 首页头部下方新增同款「温馨提示」卡（`ui/components/DailyTipCard.kt` + `util/DailyTip.kt`）：
  Miuix `SkipperCard` + `CardTitle("温馨提示")` + 右上角金色「每日一句」。

## 二、轮换规则（两端一致）

- 文案共 **31 句**，WebUI `DAILY_TIPS` 与 APK `DailyTip.TIPS` 同一份原创文案，一字不差。
- 取模算法：`index = floorMod(LocalDate.toEpochDay(), 31)`；
  WebUI 用 `Math.floor(Date.UTC(y, m, d) / 86400000)` 得到同一「本地日期序号」再取模。
  因此同一天两端显示同一句，每过一天自动换下一句，31 天一个循环、相邻两天必不同；跨年同样稳定。
- WebUI：`refreshDailyTip()` 在 `bindUI()` 启动时调用一次，并在 6 秒自动刷新定时器里顺带重算（按日期键短路，同一天零开销），
  页面常驻跨过零点也会自动换句；文案写入走已有的 `setText` 差值写入。
- APK：`DailyTipCard` 内部 `LaunchedEffect` 只等「到下一个本地零点」的毫秒数（上限 6 小时兜底，处理休眠/时区变化），
  到点后按新日期重算；只在这张卡内部重组，不影响首页其它内容。
- 文案风格：温和、慢悠悠的老爷爷碎碎念路数（「日子呀，要慢慢过」「累了就歇歇脚」），
  全部为原创，**不署名、不假托游本昌先生或任何真人**，避免把原创句子安到真人头上。

## 三、版本与验证

- 模块 `v1.9.7` / `10100`；APK `0.4.6-m22` / versionCode 24；`service.sh` 的 `APP_VER` 对齐 24；内置 `apk/yaoguangxiao-skip.apk` 同步为 m22；
  `updates/manifest.txt` 由 `tools/make_manifest.py` 重新生成。
- 回归：WebUI 73/73（新增 S18：温馨提示已展示 / 同一天文案一致 / 第二天换一条 / 跨年也有文案，用假 `Date` 固定日期验证）；
  JVM 57/57；APK 冒烟 12/12（versionCode 24 / 0.4.6-m22）；模块 P0 85/85。