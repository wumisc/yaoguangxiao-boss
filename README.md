# 姚广孝 BOSS

> 去广告 · 跳广告 · 杀掉一切广告
> 基于 KernelSU 4.2.0 的 hosts 规则拦截模块，仅供学习参考。

## v2.0.0 / APK 0.5.0-m24（2027-01-01）

深度性能优化，不改规则、不改协议。**模块侧**：`import-learn` 合并从逐行 fork（`normalize` + 白名单每行 `tr|sed` 再套 113 行）改成一条 awk 在内存里一次算完，100 条学习结果导入合并 108.8 秒 → 0.145 秒（约 750 倍），awk 异常自动落回旧实现；`write_counts` 合并为一次 awk；`ui-status` 再用 shell 内建 `read`/`case`/参数展开替代 `tr|head`、`sed|head`、`config_bool`、`pidof|awk|head` 与两次 `date`，Linux 实测单次 69 ms → 31 ms。**APK 侧**：无障碍热路径去分配——干净文字清洗直接返回原串、`NodeFeatures` 不再复制小写串、`Safety.isBlocked` 不再拼 `"$it."`、`SdkCatalog` 前缀匹配零分配且 `LearnCoordinator` 不再建 2×节点数的名字 List、版本号查询加缓存；自家界面事件直接跳过；心跳不再每 15 秒重写 `status.json`，状态没变只 `setLastModified` 更新 mtime（模块 `appFresh` 看的就是 mtime），状态变化才整份重写；`setCurrentPackage` 常见路径不再抢锁。**WebUI**：三个开关的写命令与 `ui-status` 刷新合并成一条命令一次桥接往返，丢分隔符自动回退单独刷新。APK 升到 0.5.0-m24 / versionCode 26，`service.sh` 的 `APP_VER` 对齐 26，module.prop v2.0.0 / 10200，`updates/manifest.txt` 重新生成。详见 `docs/SKIPPER-V2-DEEP-PERF.md`。

## v1.9.9（2026-12-31）

修 WebUI 在 KernelSU 3.x（mui，`https://mui.kernelsu.org`）下打不开的问题：页面报「未能连接模块 / 桥接无回显」。根因是两个假设错了——新管理器的 `ksu.exec` 原生签名是 `exec(cmd, optionsJson, callbackFuncName)`，回调必须是全局函数「名字」，传 JS function 会被转成源码拼进 eval 导致语法错、回调永远不来；而单参同步版 `ksu.exec(cmd)` 底层是 libsu `fastCmd`，只回输出的最后一行，探针只拿到 `YGB_VER=...` 找不到 `YGB_READY`。现在首选通道改为三参命名回调 `ksu.exec(cmd, '{}', name)` 拿完整 stdout+stderr（含超时清理与 Promise 分支兼容），`attempt()` 不再接受同步字符串（拒绝把最后一行当全量），老分支函数回调 / execCommand / shell / run / Promise 版保留为备用通道并只给 1.2 秒窗口；主通道默认 8 秒，开关/重载/同步等耗时命令按调用放宽到 15–60 秒，失败通道逐条写进诊断链。APK 未改，仍是 0.4.7-m23。详见 `docs/SKIPPER-WEBUI-KSU3-BRIDGE.md`。

## v1.9.8 / APK 0.4.7-m23（2026-12-27）

自动学习补齐最后一段：**低功耗后台学习 → 广告检测/标注 → 自动写进规则**。L2 深度补扫正式接通：L0/L1 没认出的包进队列，JobScheduler 只在「充电 + 熄屏空闲 + 电量不低 + 无网络」时拉起独立 `:learner` 进程（不初始化主进程存储/监听/心跳，`SkipperApp` 直接跳过），单次最多扫 1 个包、≤24MB dex、≤10 秒、最低线程优先级，电量 <30% 延后、温度 ≥MODERATE 放弃、每天最多 1 个；纯 Kotlin 流式扫 `classes*.dex` 字符串，末尾不完整域名片段留到下一块，跨块不漏也不产生假域名。检测到的广告域名用 `assets/learn/ad_brands.tsv`（57 个品牌 token）与 `sdk_domains.tsv` 按标签边界标注 SDK（穿山甲/Google Ads/优量汇/阿里妈妈/快手联盟等），确认规则统一为「累计 ≥2 次 / ≥2 个 App / ≥2 个版本」，主进程与 `:learner` 共用 `LearnRules`。APK 学习中心新增深度补扫开关、上次补扫结果（包/结果/标注条数/时间）与中文 SDK/来源标注。模块侧：`service.sh` 开机导入后起 600 秒一次的后台循环，只 `stat` 一次 `learned.tsv` 的「修改时间:大小」，有变化才 `import-learn`；自动写入改为默认开（`learn_auto_on`，`ygb learn-auto-off` 写 `state/learn_auto_off` 可关），导入后直接重建并挂载 hosts。APK 升到 0.4.7-m23 / versionCode 25，`service.sh` 的 `APP_VER` 对齐 25 并同步内置 APK。详见 `docs/SKIPPER-M23-AUTO-LEARN-BG.md`。

## v1.9.7 / APK 0.4.6-m22（2026-12-25）

新增「每日温馨提示」：WebUI 页脚上方与 APK 首页头部下方各加一张温馨提示卡，共 31 句原创文案，语气走温和慢悠悠的老爷爷碎碎念路数（不署名、不假托真人）。两端同一份文案、同一套取模算法（本地日期 epochDay % 31），同一天显示同一句，每过一天自动换下一句，31 天循环；WebUI 在 6 秒自动刷新里顺带按日期键重算，页面常驻跨零点也会换；APK 卡内定时到下一个本地零点自动换句。APK 升到 0.4.6-m22 / versionCode 24，`service.sh` 的 `APP_VER` 对齐 24 并同步内置 APK。详见 `docs/SKIPPER-M22-DAILY-TIP.md`。

## v1.9.6 / APK 0.4.5-m21（2026-12-21）

深度流畅度优化，不改规则、不改协议。真机侧：无障碍服务不再每条内容事件都查一遍窗口列表（输入法窗口结果缓存 400ms，输入法 STATE 事件强制重查）；工作窗口已过或本窗已点满后的「空闲期」，内容事件抓树从 70ms 放宽到 800ms（切 App 不降频、STATE 事件永远放行）；引擎判定不再每帧分配适用规则列表，快照映射去掉循环内重复读取与扩容。App 侧：学习存储首帧先发配置、四份 TSV/JSON 的整表读盘挪到 IO 线程，`LearnCoordinator.start()` 不再重复 refresh；`LearnUiState.currentPkg` 提到第一位让 StateFlow 去重短路，5s 节流内的状态写盘不再唤醒 IO；学习中心「是否已学」改哈希集合 O(1) 查询并缓存候选/已学视图。模块脚本：`count_valid`/`count_cand`/`count_queue`/`config_bool`/`count_get` 与 `ui-status` 里 8 个 `module_status` 字段全部单进程化，`ui-status` 单次 fork 估算约 55–60 → 约 15，Linux 测试机实测单次耗时 235ms → 121ms。WebUI：`render()` 全部差值写入、状态不变轮询零 DOM 写入；启动把桥接探测/目录定位/版本号合并成一次 exec。APK 升到 0.4.5-m21 / versionCode 23，`service.sh` 的 `APP_VER` 对齐 23 并同步内置 APK。详见 `docs/SKIPPER-M21-DEEP-PERF.md`。

## v1.9.5 / APK 0.4.4-m20（2026-12-15）

这一版只做流畅度，不改规则、不改拦截逻辑。WebUI 三个开关改成「点击即翻转 + 每开关独立收敛」：不再用全局 `busy` 丢弃点击，桥接慢时连点只发最终态，命令在途显示很轻的 `pending` 呼吸，刷新回包也不会把刚点的结果顶回去；自动刷新从每 5 秒跑 4 条命令（`ui-status`/`list`/`white`/`learn-cand`）降为每 6 秒只跑 1 条 `ui-status`，列表只在操作后刷新，内容没变不重建 DOM；背景光晕去掉整页 `filter: blur(2px)`，玻璃卡模糊 18px→12px，开关过渡改合成器属性并补 `:active` 按压与「减少动态效果」适配。APK 把每个 Tab 拆成独立入口收集状态，设置/命中/诊断变化不再让整棵 AppRoot（含液态玻璃导航栏）重组；首页 5 秒时钟和 1 秒诊断各自关在小组件里；`hits` 计数用 `remember(hits)` 缓存；记录页由「一次性组合最多 300 张卡」改为 `LazyColumn` 按需组合；设置写盘只写变化项、值没变不写。APK 升到 0.4.4-m20 / versionCode 22。详见 `docs/SKIPPER-M20-SMOOTH.md`。

## v1.9.4 / APK 0.4.3-m19（2026-12-05）

修掉跳广告服务打断输入的问题：输入法弹出（窗口列表里存在 `TYPE_INPUT_METHOD`）或事件来自输入法包名时，无障碍服务整窗静默——不抓树、不学习、不点击；引擎再加一层保险，窗口里只要有 `focused && editable` 的输入框就直接返回 `FOCUSED_INPUT`。对应现象是闲鱼改收货地址时点输入框、键盘立刻自己收回。APK 升到 0.4.3-m19 / versionCode 21，内置包同步更新。顺带修掉 `lastImportAt` 跨秒导致的偶发测试抖动。

## v1.9.3 / APK 0.4.2-m17（2026-12-03）

修掉学习总开关的“默认开启”回弹：App 的 `learn_config.json` 默认 `learnEnabled: true`，旧逻辑让它压过模块的 `state/learn_master`；现在模块状态优先，并在 App 首次启动前补种配置，App 旧配置里的 true 不会再顶回关闭状态。WebUI 三个开关都改为点击即时切换、命令失败回滚，不再出现 toast 已关但开关仍金色的窗口。日志补写开关/规则审计记录，继续用「复制日志」写入剪贴板。公共规则按 anti-AD / AdGuard / AdAway / AdBlock Hosts Lite 最新快照重建，统一为精确域名颗粒度：精选 251 + 增强 21650 = 21901 条。详见 `docs/SKIPPER-M18-3-SWITCH-RULES.md`。

## v1.9.2 / APK 0.4.2-m17（2026-12-03）

「查看日志」改成「复制日志」：WebUI 拉取最近 60 行运行日志并直接写入剪贴板，优先用 `navigator.clipboard`，不支持时回退 `execCommand`；两种都失败就把日志展开成可选文本，长按全选复制。页面启动时预取一次日志，点击复制走缓存，避免异步拉取后丢失剪贴板手势。详见 `docs/SKIPPER-M18-2-LOG-CLIPBOARD.md`。

## v1.9.1 / APK 0.4.2-m17（2026-12-03）

修复「学习总开关关不掉」：App 未启动、`/data/data/com.wumisc.skipper/files/learn` 还不存在时，旧逻辑只去改 App 的 `learn_config.json`，会直接返回 `ERR`，所以开关一直停在默认开。现在模块侧新增 `state/learn_master`（0/1）作为 App 配置尚未生成时的兜底状态，不再依赖 App 数据目录；App 已安装时会自动补 `files/learn` 和 `learn_config.json`，把关闭状态同步给 App。WebUI 关闭/开启都能立即生效，App 未运行时也只需点一次。详见 `docs/SKIPPER-M18-1-SWITCH-FIX.md`。

## v1.9.0 / APK 0.4.2-m17（2026-12-02）

「姚广孝学习」区简化为只保留总开关：诊断、智能探针、深度补扫、自动写入 hosts 不再单独露出，学习能力统一由总开关门控。所有开关补齐 `role="switch"` / `aria-checked`，关闭态显示「关」、开启态显示「开」；点击总开关后立即更新视觉，不再出现 toast 已关、开关仍金色的刷新空窗。APK 原生代码未改，仍是 0.4.2-m17，本版只需更新模块。详见 `docs/SKIPPER-M18-LEARN-UI.md`。

## v1.8.9 / APK 0.4.2-m17（2026-12-02）

继续做功耗与稳定性优化。引擎侧每个节点只做一次文字清洗，先筛掉不可点/无尺寸节点，再按规则匹配；前端把统计、记录、学习、规则等状态拆到各自页面收集，停在规则页/设置页时首页统计不会再每秒触发重组；诊断刷新从「每个结论强制刷新」降为最多 1 秒一次；FileObserver 回调和启动监听都加了异常隔离。详见 `docs/SKIPPER-M17-PERF.md`。

## v1.8.8 / APK 0.4.1-m16（2026-12-02）

新增深色/浅色跟随系统：KSU WebUI 监听 `prefers-color-scheme` 实时切主题；APK 继续支持跟随系统/浅色/深色，补上启动窗口底色与状态栏图标明暗切换。同时做了一轮功耗和稳定性优化：高频内容事件先节流再抓树、调试字符串懒加载、规则/配置/屏幕尺寸缓存、命中记录写盘移到 IO、建议写盘合并、屏幕熄灭后心跳降到 60 秒、前台时钟降到 5 秒且仅 RESUMED 运行、无障碍事件外层异常保护、学习窗口缓存改并发容器。详见 `docs/SKIPPER-M16-THEME-POWER.md`。

## v1.8.7 / APK 0.4.0-m15（2026-12-02）

修复 KSU WebUI 在部分管理器的 `exec` 只回传复合命令最后一段时出现的“模块状态读取失败”：优先使用分隔标记批量读取，标记缺失时自动回退为 `ui-status` / `list` / `white` / `learn-cand` 逐条读取；状态 JSON 改为扫描整段输出中的 `"schema"` 行，不再死认最后一行。APK 不变，仍是 m15 液态玻璃导航栏。

## v1.8.6 / APK 0.4.0-m15（2026-11-30）

底部导航升级为 `liquid-glass-navbar` 1.1.3 的液态玻璃悬浮胶囊：实时模糊背景、边缘折射/色散、选中胶囊弹簧跟手，四个 Tab 带图标 + 文字，OLED 防烧屏微移默认开启。因为库要求 minSdk 33，APK 的 minSdk 从 29 提升到 33；保留 m14 的姚广孝学习总开关与姚广孝诊断开关。详见 `docs/SKIPPER-M15-NAVBAR.md`。

## v1.8.5 / APK 0.3.3-m14（2026-11-30）

新增两个共享开关：**姚广孝学习总开关**与**姚广孝诊断**。App 设置页、姚广孝学习页和 KSU WebUI 三处都可操作，状态写入 `learn_config.json`（`learnEnabled` / `diag` 字段），由 App FileObserver 实时重载。关掉学习总开关后：App 不跑探针、不接受手动学习、模块不导入新域名，但已有规则和 hosts 拦截继续生效；关掉诊断后：App 不统计事件/节点/未命中原因，诊断卡只显示关闭状态。详见 `docs/SKIPPER-M14-SWITCHES.md`。

## v1.8.4 / APK 0.3.2-m13（2026-11-29）

联动协议 v2：App 每 15 秒写心跳，模块用 `status.json` 新鲜度 + 进程状态判断 `appReady`；`learn_request.json` 增加 App 回执，`module_status.json` 区分导入成功/失败并保留上次成功时间；`import-learn` 改为 staged 原子合并，新增 `sync-learn` 一键同步并应用；KSU WebUI 单次 bundle 刷新、5 秒自动刷新、请求待处理防连点。APK 首页文案改为「姚广孝发力中 / 姚广孝诊断 / 姚广孝学习」。详见 `docs/SKIPPER-M13-LINK-V2.md`。

---

## 一、它做了什么

用 hosts 规则在内核层把广告域名直接"指到黑洞"：App 发起请求 → 系统解析域名 → 命中规则 → 请求根本发不出去。

因为拦截发生在 **请求层**，所以不挑 App、不需要 Xposed、不注入进程，安装即生效：

- 开屏广告、插屏、Banner 的广告图文请求（广点通 / 穿山甲 / 优量汇 / Google AdMob 等）
- 广告 SDK 的曝光、点击、归因上报
- MIUI / 华为 / OPPO / vivo 系统级推广接口
- 新闻、浏览器、工具类 App 的第三方广告联盟请求

## 二、规则清单一览（精选 251 + 增强 21650 = 21901 条生效域名）

| 分类 | 条数 | 说明 |
| --- | ---: | --- |
| 1. 国际广告 / 归因 / 统计 | 24 | AdMob、DoubleClick、GA、Facebook/TikTok 统计 |
| 2. 国际广告交易平台 SSP/DSP | 47 | AppNexus、Criteo、Taboola、Rubicon 等 |
| 3. 国际移动广告 SDK | 29 | AppLovin、Unity Ads、ironSource、Vungle 等 |
| 4. 字节跳动 · 穿山甲 / 巨量 | 12 | pangolin / pangle / gromore 全链路 |
| 5. 腾讯 · 广点通 / 优量汇 | 8 | 含素材 CDN `ugdtimg.com` |
| 6. 阿里 · 阿里妈妈 / 友盟+ | 12 | adash、mmstat、umeng、cnzz |
| 7. 百度 · 移动联盟 | 8 | mobads、pos、cpro、hm |
| 8. 快手 · 磁力金牛 | 4 | ad / union / adkwai |
| 9. 手机厂商广告 | 15 | 小米 MIUI、华为、OPPO、vivo、三星 |
| 10. 国内第三方广告 / 统计 SDK | 20 | 新浪、网易、知乎、微博、360、WPS 等 |
| 11. 开屏 / 插屏聚合复用域名 | 9 | 被大量 App 复用的聚合入口 |
| 12. 并入的广告 SDK 主干端点 | 64 | 来自 SM 2.9 精选：穿山甲 `pglstatp`、快手 `adkwai`、秒针、多盟、voiceads、tradplus 等 |
| **合计** | **251** | 原始 188 行 + 并入 64 条（重复项自动去重） |

另有 **9 条高风险条目**（`graph.facebook.com`、`app.adjust.com`、`branch.io`、`api.getui.com`、`api.jpush.cn` 等）默认注释，可能影响登录/推送/归因，按需取消注释启用。

> 每条域名同时写 `0.0.0.0` 与 `::1`，实际 hosts 为 21901 条域名 / 43810 行（含注释与 localhost 两行）。

### 增强规则包 `lists/boost.txt`（21650 条）

v1.1.0 起接入公开广告清单，补齐 200 个头部 App 背后长尾广告联盟：

| 来源 | 条数 | 说明 |
| --- | ---: | --- |
| anti-AD 精选（仍存在于最新域名清单） | 4459 | `github.com/privacy-protection-tools/anti-AD`，2026-12-03 快照；失效项已淘汰 |
| AdGuard Chinese Filter · adservers + firstparty | 226 | `github.com/AdguardTeam/AdguardFilters`，中文第三方广告联盟 |
| AdAway 官方 hosts | 6363 | `adaway.org/hosts.txt`，最新快照 |
| AdBlock Hosts Lite（国内合并规则） | 7742 | `github.com/217heidai/adblockfilters`，已做 hosts 可执行化 |
| SM 2.9 长尾规则（已过滤误伤项） | 2856 | 并入增强包，可随强力模式整体关闭 |
| 广告 SDK 直补（手工核验） | 4 | 广点通素材、阿里妈妈、秒针等主干端点 |
| **合计（已剔除与精选重复）** | **21650** | 仅精确域名，无正则、通配符、URL path |

> 已校验：两份清单均未包含 `qq.com` / `weixin.qq.com` / `alipay.com` / `taobao.com` / `xiaomi.com` / `umeng.com` / `getui.com` 等登录、支付、推送类关键域名；公共规则还会跳过 `.gov.cn` / `.edu.cn`、`passport.*`、`config.*` 等关键入口，不存在整域误杀。

## 三、目录结构（KSU 4.x 标准模块）

```
姚广孝BOSS/
├── module.prop              # 模块信息（id / name / version / description）
├── post-fs-data.sh          # 开机最早的阶段：生成规则 + bind mount
├── service.sh               # 开机后期守护 90s，防止 ROM 重挂 /system 导致失效
├── action.sh                # 管理器里「执行」按钮的输出
├── uninstall.sh             # 卸载时解除挂载，恢复系统 hosts
├── bin/ygb                  # 核心控制脚本（CLI + WebUI 后端）
├── lists/
│   ├── base.txt             # 精选规则 251 条（按广告联盟分类）
│   ├── boost.txt            # 增强规则 9181 条（anti-AD + AdGuard 中文 + SM 长尾）
│   ├── user.txt             # 自定义规则（WebUI 写入）
│   └── white.txt            # 白名单（放行）
├── build/hosts              # 运行时生成的最终 hosts
├── webroot/                 # KSU WebUI 控制面板
│   ├── index.html
│   ├── style.css
│   └── app.js
└── META-INF/                # 通用刷机包结构（兼容 Magisk/APatch 安装器）
```

## 四、安装

1. 手机已 root 且为 **KernelSU 4.2.0**（KernelSU / KernelSU Next 均可）。
2. 打开 KSU 管理器 → 模块 → 从本地安装 → 选择 `姚广孝BOSS_v1.0.0.zip`。
3. 重启（首次需要，之后改规则无需重启）。
4. 重启后在模块卡片点开 **WebUI** 即可管理。

> 手动安装也可：把 `姚广孝BOSS/` 目录整体推到 `/data/adb/modules/yaoguangxiao_boss/`，重启生效。

## 五、WebUI 能干什么

| 功能 | 说明 |
| --- | --- |
| 总开关 | 一键开启 / 关闭。**关闭 = 停止全部规则 + 还原系统 hosts**，任何动作都不会偷偷挂回 |
| 强力模式 | 增强规则包单独开关：开启=21901 条全量；关闭后 21650 条增强规则立即从生效清单中移除，仅留 251 条精选，hosts 当场重建并重新挂载，无需重启 |
| 数据面板 | 生效域名数、内置规则数、增强规则数、自定义数、白名单数、挂载状态 |
| 立即重载规则 | 改完规则立即 rebuild + remount，不用重启 |
| 添加自定义规则 | `ad.example.com`；`*.example.com` 实际只拦主域（hosts 无通配能力） |
| 白名单放行 | 被误伤时救场，支持 `*.example.com` 后缀通配 |
| 复制日志 | 拉取最近 60 行并写入剪贴板，失败时展开日志可长按复制 |
| 恢复系统 hosts | 立即 umount，系统立刻回到原始 hosts |

## 六、命令行（高级玩法）

```sh
su -c 'sh /data/adb/modules/yaoguangxiao_boss/bin/ygb status'
su -c 'sh .../bin/ygb add ad.example.com'
su -c 'sh .../bin/ygb white-add pay.example.com'
su -c 'sh .../bin/ygb off'    # 暂停
su -c 'sh .../bin/ygb on'     # 恢复
su -c 'sh .../bin/ygb apply'  # 重载
```

## 七、原理与关键代码

核心就两步：**生成 hosts** + **bind mount 覆盖系统 hosts**。

```sh
# post-fs-data.sh
sh $MODDIR/bin/ygb build             # 合并 base+user，剔除 white，生成 build/hosts
sh $MODDIR/bin/ygb mount             # mount -o bind build/hosts /system/etc/hosts
```

`ygb` 里的挂载逻辑（带重试，规避部分 ROM 的时序问题）：

```sh
mount -o bind "$BUILD_FILE" /system/etc/hosts
```

> v1.2.1 修复：规则文件改为**原地覆盖**（不替换 inode），并在每次切换后强制 `umount` 再 `mount`。否则 bind mount 仍指向旧文件，关闭强力模式会看起来"没生效"。

生成规则时同时写入 IPv4 与 IPv6 两条：

```
0.0.0.0 ad.example.com
::1     ad.example.com
```

只写 IPv4 的话，IPv6 网络下 App 仍可能通过 AAAA 查询拿到真实地址，所以两条都要。

## 八、边界与已知限制（重要，别被"杀掉一切广告"骗了）

1. **DoH / DoT 会绕过 hosts**。Chrome、部分 App 走加密 DNS，不走系统 resolver，hosts 拦不住。可在设置里关掉浏览器的安全 DNS。
2. **写死 IP 的广告请求拦不住**。少数 SDK 直接用 IP 请求，不走域名解析。
3. **已缓存的广告**会照常显示一次，下次才生效。
4. **"跳广告" ≠ 跳过等待**。hosts 是让广告加载失败，多数 App 因此直接进主界面；但部分 App 在广告请求失败后会显示"加载失败"占位或延长等待，这类必须靠 Hook（LSPosed）处理，hosts 做不到 100%。
5. 个别 App 把**内容接口**和**广告接口**放同一域名，会被误伤 → 加白名单解决。
6. **hosts 天生不支持通配符**。`0.0.0.0 *.foo.com` 不会被系统识别，所以本模块会把 `*.foo.com` 落成 `foo.com`；要拦子域必须逐个写明（白名单里反过来支持后缀通配，因为是模块自己算的）。

## 九、免责

本项目仅用于学习 Android 模块机制与 DNS/hosts 拦截原理，请勿用于任何商业用途或绕过平台正当商业模式。使用产生的任何后果由使用者自行承担。

## 十、WebUI 连不上 / 一直"读取中"怎么办

v1.3.0 起面板自带诊断条：连接失败会直接显示 `window.ksu` 是否存在、可用方法列表、尝试链和页面地址，并支持"重新连接"。常见原因与排查：

1. **管理器不支持 WebUI**：部分 KernelSU 分支需要自己实现 `webroot`，若 `window.ksu` 为 undefined，面板只能当只读页面，请在终端用命令管理。
2. **执行环境 PATH 极简**：v1.3.0 已在 `ygb` 内显式补 `/system/bin`，并将调用改为绝对路径 `/system/bin/sh`，该问题已修。
3. **模块目录不同**：面板会自动在 `/data/adb/modules/yaoguangxiao_boss` 与 `/data/adb/modules_update/yaoguangxiao_boss` 之间探测。

终端验证命令：

```sh
ls -l /data/adb/modules/yaoguangxiao_boss/bin/ygb
/data/adb/modules/yaoguangxiao_boss/bin/ygb status
/data/adb/modules/yaoguangxiao_boss/bin/ygb ui-status
```

能正常输出 JSON 说明模块侧没问题，问题在 WebUI 桥接层；把面板里的「复制诊断信息」内容贴给开发者即可定位。

---

**姚广孝 BOSS** · 一身黑衣，专干脏活。广告，一个都别想跑。

## 十一、自测靶场（v1.5.0）

模块自带两套可复现的自测，源码外挂在项目的 `tests/` 目录，不进入刷机包。

**① 功能靶场**（`tests/sandbox/`）：用 Linux user namespace + chroot 造一个假安卓根（`/system/bin`、`/system/etc`、`/data/adb/modules`），mount 用真实的 `mount(2)` 系统调用，因此 bind mount、inode、umount 全部是真语义，不是打桩。

```sh
./tests/sandbox/run.sh          # 需要 unshare 权限
# 51 项断言：首启、状态 JSON、强力模式、总开关、暂停态、自定义规则、白名单、通配、
# 脏数据、零规则、自愈、日志裁剪、并发、守护脚本、权限、卸载还原
```

**② WebUI 靶场**（`tests/webui/test.js`）：Node + 假 DOM + 假 `ksu` 桥，验证回调式/Promise 式桥接、无桥接降级、开关命令下发、脏数据提示。

```sh
node tests/webui/test.js        # 13 项断言
```

**本轮抓到并修掉的 BUG（v1.3.1）**

| # | 问题 | 影响 | 修法 |
| --- | --- | --- | --- |
| 1 | 桥接策略缓存把「命令」一起缓存了，后续所有请求都在执行第一次的 `echo YGB_READY` | **面板永远"读取中"的根因** | 只缓存通道种类，每条命令重建执行器 |
| 2 | `count_rules` 用 `grep -c ... || echo 0`，0 命中时输出 `0\n0` | 规则为空时 JSON 非法 | 先取变量再兜底 |
| 3 | 并发 `apply` 共用同一个 `build/hosts.tmp` | 规则文件被互相冲成空，界面显示 0 条 | 临时文件带 `$$`，构建+挂载同锁 |
| 4 | 挂载重试 8 次，失败后不清层 | 极端情况下叠多层 bind | 已挂载直接跳过；失败先 umount 再重试 |
| 5 | 暂停后 `apply` / 加规则 / `service.sh` 仍会 mount | **暂停了又被偷偷挂回** | `mount_hosts` 统一拦截 `state/off`；守护循环每轮复查 |
| 6 | `service.sh` 90 秒守护期间不感知暂停 | 用户刚关掉又被重新挂上 | 循环内每轮检查 flag |
| 7 | 手动编辑列表写入 `0.0.0.0 ad.com` 等格式时计数与生效不一致 | 统计虚高 | 计数按合法域名归一化后再统计 |
| 8 | `white-del` 空参数会误删空行 | 脏数据 | 补空值校验 |
| 9 | `post-fs-data.sh` / `service.sh` 用 `[ -f ] && exit 0`，未命中时返回 1 | 管理器可能记为失败 | 改显式 `if` 并 `exit 0` |
| 10 | `uninstall.sh` 只解 `/system/etc/hosts` | system-as-root 机型残留挂载 | 两种布局都解 |

## 十二、SM 规则是怎么并进来的（v1.5.0）

从「SM广告丢那吗 hosts 2.9」（酷安@下个ID見）里取用规则，**没有整包照搬，也没有做第三层开关**：能常开的伞柄进精选，长尾进增强。

| 环节 | 数量 | 处理 |
| --- | --- | --- |
| 原始 `0.0.0.0` 行 | 4937 | 仅取拦截行；作者的 GitHub/FCM 加速行（185.199.x 等）全部丢弃 |
| 作者白名单 | 81 | 全部并入放行名单 |
| 作者自标风险（误伤/副作用/无网/打不开） | 79 | 剔除 |
| 功能关键词（login/pay/push/dns/map…） | 384 | 剔除 |
| 内容 CDN（gtimg/qpic/aliyuncs…） | 67 | 剔除，拦了图片视频全挂 |
| 推送 / 云存储厂商主域 | 143 | 整体放行（见下） |
| **并入精选** | **64** | 广告 SDK 主干端点，永久常开 |
| **并入增强** | **4048** | 长尾，可随强力模式关闭 |

### 推送 / 云存储为什么整体放行

`*.igexin.com`（个推）、`*.jiguang.cn`（极光）、`*.amazonaws.com`（S3 通用对象存储）这三个域在规则里命中 143 条，但拦掉就是真正的事故：个推/极光是推送通道，S3 是大量 App 的图片与配置仓库。宁可漏掉几条广告，也不让消息和图片挂掉。

另外从各包统一清出 13 条功能域：HTTPDNS（`httpdns.music.163.com`，拦了网易云直接没网）、`android.push.126.net` 等 6 条推送、`mhdpay.1391.com` 支付、12306、腾讯视频配置与播放接口、千千音乐播放器。放行名单现为 97 条，靶场有「白名单零命中」断言守着。

### 总开关的语义（重要变化）

以前关闭只是"暂停挂载"，规则文件还在生成；现在 `off` 是一次彻底停机：

1. 立即 umount，`/system/etc/hosts` 逐字节回到系统原版；
2. `state/off` 落盘，重启、开机脚本、守护脚本、手动 mount、加规则、切强力模式，全部不会把 hosts 再挂回去（靶场 9 项断言专门盯这条）；
3. 面板与 CLI 的"生效域名"归零，"内置/增强"只作为规则库条数展示。

## 十三、内置「姚广孝 · 跳过」App

模块里带了一个 1.7 MB 的开屏跳过 App（`apk/yaoguangxiao-skip.apk`），**装模块就顺手装上**，不用再单独找 APK：

- 安装模块时由 `customize.sh` 直接 `pm install`；
- 开机时 `service.sh` 再检查一次（没装上、或被卸载、或版本旧了都会重装），版本号记在 `state/app.ver`；
- 卸载模块时 `uninstall.sh` 会把 App 一并卸掉，不留孤儿；
- App 界面是四页联动（首页 / 规则 / 记录 / 设置），Compose + Miuix 重写，设计说明见 `docs/SKIPPER-UI-DESIGN.md`
- App 只有无障碍权限，不联网、不申请应用列表权限。

App 只做一件事：窗口切换后 3 秒内找到「跳过」并点一下；金融、支付、政务、系统界面永不动作。**它不屏蔽广告、不改别人的界面**——屏蔽归 hosts 模块，点击归这个 App，两个产品分开交付、分开说清。

首次使用需要手动开无障碍（系统限制，任何 App 都绕不过）：设置 → 无障碍 → 已下载的应用 → 「姚广孝 · 跳过」。暂停模块拦截（总开关关闭）不影响 App 使用。
