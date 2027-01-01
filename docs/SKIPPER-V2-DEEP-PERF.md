# 姚广孝 BOSS v2.0.0 · 深度性能优化

日期：2027-01-01　模块 `v2.0.0`（versionCode `10200`）　APK `0.5.0-m24`（versionCode `26`）
规则不变（精选 251 + 增强 21650 = 21901），协议不变（schema 2 / link 2），只改性能路径。

这一版把「学习结果导入」「无障碍事件热路径」「App 状态心跳」「WebUI 开关往返」「模块 ui-status」五条最常跑的链路重新过了一遍。
所有优化都保留旧行为与兜底路径，并有靶场逐条对拍。

## 一、模块 `bin/ygb`：学习导入从 111 秒 → 0.15 秒

`do_import_learn()` 旧实现逐行处理 App 的 `learned.tsv`，每一条都要：

- `normalize()`（`tr | sed` 两个进程）
- `is_whitelisted()`：把 113 行白名单逐行再跑 `tr | sed | tr | sed`（每行约 4 个进程）
- `grep -qxF` 查重 + `append_line()`（`tail | wc`）

100 条学习结果 × 113 行白名单 ≈ 5 万多次进程创建。Linux 实测：

| 场景 | 旧实现 | v2.0 | 提升 |
| --- | --- | --- | --- |
| import-learn 合并 100 条（`learn-auto-off`，只测合并） | ≈ 108.8 秒 | 0.145 秒 | 约 750 倍 |
| import-learn 完整流程（含 build_hosts，测试机非 root 挂载重试 2.4 秒） | 111.5 秒 | 2.84 秒 | 约 39 倍 |
| ui-status 单次（连跑 10 次均值） | 69 ms | 31 ms | 2.2 倍 |

新实现：

- 整个合并在**一条 awk** 里完成：BEGIN 读白名单（精确 + `*.foo.com` 通配）与保护域（15 个大厂主域），
  读入已有 `learned.txt`（注释/空行原样保留）建去重集合；主循环按 `learned.tsv` 第一列做
  normalize、合法域名校验、保护域/白名单/去重过滤，新增行追加、计数写临时文件。
- awk 异常时自动落回 `do_import_learn_legacy()`（原逐行实现原样保留），功能不丢。
- 2000 条上限、事务式 `.new` → rename、失败回滚、`module_status.json` 回写语义全部不变。

`write_counts()` 也合并为一次 awk：`build/hosts` 的规则行数 + 四份列表各自去重有效计数，
一次扫完（原来 1 次 grep + 4 次 awk，boost 21673 行被解析两遍），fork 6 → 2（awk + date）。

`do_ui_status()` / 公共小函数继续削进程：

| 位置 | 旧行为 | v2.0 |
| --- | --- | --- |
| `master_state_raw` | `tr -dc '01' | head -c 1` 每次 2 个进程 | `read` 内建读一行，`case` 取 0/1；旧格式才退回 tr/head |
| `config_bool`（diag / learnEnabled） | 每次起 awk | 单行 JSON 用 `read` + `case` 匹配 `"key":true/false`；带空格/多行旧格式才退回 awk |
| `appVersion` 提取 | `sed | head` 两个进程 | `read` 读一行 + 参数展开，校验字符集 |
| `lastImport` 提取 | `cat | tr | head` 三个进程 | `read` 直接取第一行 |
| App 进程判断 | `pidof | awk | head`，空时再 `ps | grep | grep | awk | head` | `pidof >/dev/null` 只看退出码；没有 pidof 才 ps 兜底 |
| 时间 | `date +%s` + `date '+%H:%M:%S'` 两次 | 一次 `date '+%s %H:%M:%S'` 拆两个变量 |
| `count_queue` | 每次 awk | shell 内建逐行读（队列 ≤ 几十行），忽略注释/空行 |
| `state_on` / `boostOn` 状态输出 | 两个 `$( ... && echo ... )` 子壳 | 先算进变量直接填 printf |

## 二、APK 无障碍热路径（commonMain + androidMain）

| 位置 | 旧行为 | v2.0 |
| --- | --- | --- |
| `SkipAccessibilityService.onAccessibilityEvent` | 自家 App 的内容事件也走整条链路（输入/滚动/切页都会触发整树映射） | 包名等于自身直接 return（不抓树、不学习、不点击） |
| `SkipAccessibilityService.activeRoot` | 最坏情况调两次 `windows` 跨进程查询 | 取一次 `windows` 本地变量再找 |
| `SkipAccessibilityService.vibrate` | 每次跳过都查一遍 `VibratorManager.defaultVibrator` | 首次取到后缓存 |
| `Labels.normalize` | 每个节点无条件 `replace×2 + trim×3`，链式新建多个字符串 | 先扫一遍判断是否真的需要清洗，干净直接返回原串（零分配）；含 NBSP/零宽空格仍走原链路 |
| `Labels.viewId` | `orEmpty().substringAfter(":id/").trim()` 恒分配 | 直接定位 `:id/` 后做一次去空白扫描，无变化返回原串、空串零分配 |
| `NodeFeatures` | 每个节点复制一份 `label.lowercase()` 再查 `setOf` | 去掉 lowercase 副本，通用文案直接 `equals(ignoreCase = true)` 比 6 个短字面量（长度 > 6 直接 false） |
| `Safety.isBlocked` | 对 16 个前缀逐个拼 `"$it."`，再复制小写包名查关键词 | 前缀用 `startsWith + 下一字符是 '.'` 零分配判断；关键词用 `contains(ignoreCase = true)` 不复制小写串 |
| `Safety.isDenied` | 列表为空也走 `any`；每项 `trim()` | 空列表立即 false；逐项 trim 后按包边界比较 |
| `SdkCatalog.match / matchAll` | 每个名字对 37 个条目各拼 `prefix + "."` / `prefix + ":"`；`match` 每次 `filter` 新建 List | `prefixHit`：`startsWith(prefix)` + 下一字符是 `.` 或 `:`（零分配）；`match` 命中才分配结果表；新增 `matchInto(name, map)` |
| `LearnCoordinator.onWindow / learnNow` | 先建 2×节点数的名字 List 再 `matchAll` | `matchUi(nodes)` 逐节点直接 `matchInto`，不建中间 List |
| `LearnCoordinator.versionCode` | 每次 `getPackageInfo` 跨进程；同一次窗口事件会问 2–3 遍 | `ConcurrentHashMap` 缓存（超 96 条清一次） |
| `LearnStore.setCurrentPackage` | `@Synchronized`：主线程每条内容事件抢同一把锁，后台写盘持锁时会卡主线程 | 先 `@Volatile` 读比对，包名没变直接返回；变了才进锁 |
| `LearnStore.heartbeat` | 每 15 秒整份重写 `status.json`（JSONObject + 写 tmp + rename，4 次/分钟闪存写） | 状态没变时只 `setLastModified`（touch，元数据，不动数据块）——模块的 `appFresh` 看的是 `stat -c %Y`，判定一致；`statusDirty`/`statusVersion` 标记有变更（或文件不在）时才整份重写，写盘期间又有新变更时不清 dirty，交给下次心跳落盘 |

## 三、WebUI：开关写命令 + 状态刷新合并成一次桥接往返

旧流程点开关要两次 exec：`ygb off` 一次往返拿 `OK`，`after()` 再 `ygb ui-status` 第二次往返。
KernelSU WebUI 每次 exec 要跨进程（新版 mui 还是原生同步执行再回调），一次往返几百毫秒到两秒。

v2.0：`execWithStatus(command)` 发 `command; echo __YGB_SEP__; ygb ui-status`，同一次回调里按分隔符拆出
「命令结果」和「最新状态」；命令成功且状态段是合法 JSON 时直接 `applyStatus()`，不再发第二次 exec；
任一条件不满足（管理器只回传第一段、状态段缺 `"schema"`）自动退回原来的 `refreshStatus(true)`。
开关控制器 `pump()` 先结算 `have/want/sending` 再应用新状态，保证 `sync()` 能采纳设备值。

## 四、测试与验证

- WebUI 靶场：102/102（新增 S22 开关单次往返、S23 丢分隔符自动回退）。
- APK JVM 靶场：新增 `HotPathRangeTest`（10 条：normalize/viewId/generic/Safety/SdkCatalog 新旧行为对拍），全部靶场合计 77/77 通过。
- 模块 P0：105/105（新增第 10 节：80 条导入 5 秒内完成、通配白名单、URL 规范化、注释保留、批内去重、无结尾换行 JSON、队列计数）。
- APK 冒烟 16/16（jvmTest 77 全过 + Release 构建 + versionCode 26 / 0.5.0-m24 等包体断言）；APK 靶场 26/26、装机靶场 7/7、学习器靶场 20/20；`service.sh` 的 `APP_VER=26` 对齐，`customize.sh` 自动读 `rules.ver=10200`。
- `updates/manifest.txt` 由 `tools/make_manifest.py` 重新生成（version=10200）。
