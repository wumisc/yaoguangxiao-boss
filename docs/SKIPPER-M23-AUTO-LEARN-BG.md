# SKIPPER m23 / 模块 v1.9.8 · 低功耗后台自动学习 → 广告检测/标注 → 写进规则

日期：2026-12-27　APK `0.4.7-m23`（versionCode 25）　模块 `v1.9.8`（versionCode 10101）
规则拦截逻辑不变；这次把「自动学习」从被动探针补成完整闭环：后台低功耗扫 dex → 广告域名检测 + SDK 标注 → 自动并入规则并生效。

## 一、学习三级探针（现在全部接通）

| 级别 | 触发 | 成本 | 产出 |
| --- | --- | --- | --- |
| L0 界面探针 | 无障碍窗口变化，复用已抓好的节点树，只看 viewId / className 前缀 | 接近 0 | `source=ui` 候选 |
| L1 清单探针 | 同一包同一版本只查一次 `PackageManager` 组件名 | 一次 binder，几十 ms | `source=manifest` 候选 |
| L2 深度补扫（本次接通） | JobScheduler：**充电 + 熄屏空闲 + 电量不低 + 无网络**，独立 `:learner` 进程 | 单包 ≤24MB dex、≤10s CPU、最低线程优先级 | `source=dex` 候选 + SDK 标注 |

L0/L1 都没认出来的包进 `queue.tsv`（最多 50 条），由 App 立刻 `LearnJobScheduler.schedule()` 排 JobScheduler 一次性任务；开关 `deep` 默认开（与原模块 `deep_on` 默认一致）。

## 二、L2 后台补扫：最低功耗约束

- **不常驻**：JobScheduler 一次性任务 + `setPersisted(true)`（`RECEIVE_BOOT_COMPLETED`），不是常驻服务、不轮询、不持 wakelock。
- **进程隔离**：`LearnJobService` 跑在 `:learner` 进程；`SkipperApp.onCreate` 检测到 `:learner` 直接返回，不初始化主进程的 LearnStore / FileObserver / 心跳协程；扫完进程随系统回收。
- **系统闸门**：`setRequiresCharging(true)` + `setRequiresDeviceIdle(true)` + `setRequiresBatteryNotLow(true)` + `NETWORK_TYPE_NONE`。
- **应用闸门**：电量 <30% 延后；`PowerManager.currentThermalStatus >= thermalLimit(2)` 放弃并 2 小时后再排（不扣当天配额）；`deepMaxPerDay`（默认 1）用完排到次日零点后。
- **硬预算**：单次最多扫 1 个包（`sourceDir` + `splitSourceDirs` 的 `classes*.dex`），≤24MB 解压字节、≤10 秒 CPU；线程 `THREAD_PRIORITY_LOWEST`；不写临时 dex 文件、不 fork `unzip/grep/awk`、不联网。
- **读完即走**：完整扫完或碰到预算上限都直接出队，不再对同一个包反复耗电；读不到 APK（已卸载/不可读）出队并记 `no-apk`。
- **不占主进程**：结果写入 `files/learn/{candidates.tsv,learned.tsv,queue.tsv,deep_last.tsv,deep_day.txt}`（全部 tmp + rename）；主进程活着时 FileObserver 见文件变化自动 `refresh()` 重载。

## 三、广告检测与标注

- 流式扫描器 `DexStreamScanner`（纯 Kotlin，`commonMain`）：
  - 按 64KB 块读 dex，**末尾没结束的域名片段（最多 512B）留到下一块拼完整**，跨块不漏也不产生“半个域名”的假命中；
  - 只认 `ad_brands.tsv` 里的广告品牌 token 和 `sdk_domains.tsv` 已登记的广告域名，token 按**标签边界**匹配（`gdt` 不会命中 `xxgdtxx.com`）；保护域（qq.com 等）一律不标；
  - 命中上限 200 条/包，去重集合有 3 万上限，只保留命中结果，不保存 dex 原文、不落盘。
- 标注表 `assets/learn/ad_brands.tsv`（57 个品牌 token → SDK 标注 + 置信度）：Google Ads / 穿山甲 / 优量汇 / 阿里妈妈 / 快手联盟 / AppLovin / Unity Ads / ironSource / Vungle / Mintegral / Sigmob / 友盟 / AppsFlyer / Adjust / Amazon Ads / 华为广告 等；`sdk_domains.tsv` 里的已知域名置信度 0.95。
- APK 学习中心标注：候选/已学行显示「中文 SDK 名（原 SDK 名）· 应用 · 命中次数 · 来源（界面探针/清单探针/深度补扫）」；「当前状态」显示最近一次深度补扫的包、结果（完成/达到预算上限/温度高已暂停/读不到 APK）、标注条数与时间；深度补扫从只读文本变为可关开关。

## 四、确认与写进规则

- 合并逻辑收口到纯逻辑 `LearnRules.applyHits`（主进程 LearnStore 与 `:learner` 的 DeepLearnRunner 共用，JVM 可测）：
  - **确认**满足任一：累计命中 ≥2 次 / 出现在 ≥2 个 App / 同一 App ≥2 个版本；
  - 确认后该域名的所有候选行标 `confirmed`，`autoImport` 开时写进 `learned.tsv`（sdk / pkg / source / confidence / updatedAt）；手动忽略的域名不复活。
- 模块侧：
  - `service.sh` 开机导入一次后，起一个极轻后台循环：每 600 秒只对 `learned.tsv` 做一次 `stat`（修改时间:大小）比对 `state/learn.import.sig`，变了才 `ygb import-learn`，不调 `dumpsys`、不读前台、不扫 APK、不持 wakelock。
  - **自动写入默认开**（v1.9.8 起）：`learn_auto_on()` 默认成立，`import-learn` 合并 `learned.tsv → lists/learned.txt` 后直接 `build_hosts + mount_hosts`；要回到“只收集不生效”执行 `ygb learn-auto-off`（写 `state/learn_auto_off` 标记），`learn-auto-on` 恢复。旧 `state/learn_auto` 仍兼容。
  - KSU WebUI 学习提示新增「深度补扫 开/关」「自动写入 开/关」。

## 五、版本与验证

- 模块 `v1.9.8` / `10101`；APK `0.4.7-m23` / versionCode 25；`service.sh` `APP_VER=25` 并同步内置 `apk/yaoguangxiao-skip.apk`；`updates/manifest.txt` 已重生成（version=10101，三份列表 sha 不变）。
- 回归：WebUI 77/77（新增 S19 深度补扫/自动写入提示）；模块 P0 93/93（新增默认自动写入、`learn_auto_off` 标记、导入即重建 hosts、后台入库循环静态断言）；JVM 67/67（新增 10 项：品牌边界标注、跨块流式扫描、跨 App/多次/跨版本确认、忽略不复活、保护域过滤、autoImport 关闭、DeepLast 往返、默认配置）；APK 冒烟 12+5/12+5（版本 25 / 0.4.7-m23 + LearnJobService / BIND_JOB_SERVICE / :learner / RECEIVE_BOOT_COMPLETED 断言）。
- 边界：APK 进程读其他 App 的 APK 受厂商 SELinux 影响时，该包记为 `no-apk` 出队，不影响 L0/L1 与规则；L2 不联网、不上报。