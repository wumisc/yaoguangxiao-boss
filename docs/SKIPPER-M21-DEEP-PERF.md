# SKIPPER m21 / 模块 v1.9.6 · 深度流畅度优化

日期：2026-12-21　APK `0.4.5-m21`（versionCode 23）　模块 `v1.9.6`（versionCode 10099）
规则不变（精选 251 + 增强 21650 = 21901），协议不变（schema 2 / link 2），只改性能路径。

## 一、无障碍事件热路径（真机卡顿/耗电最大头）

| 位置 | 旧行为 | 新行为 |
| --- | --- | --- |
| `SkipAccessibilityService.isImeScene` | 每条 CONTENT_CHANGED 都调 `windows`（跨进程查询）判断输入法窗口 | 结果缓存 400ms；输入法相关 STATE 事件强制重查；事件来自输入法包名时直接命中 |
| `SkipSession.canHandle` | 内容事件固定 70ms 节流，工作窗口已过 / 本窗已点满仍每 70ms 抓一次整树 | 空闲期（`now - openedAt > windowMillis` 或 `hits >= maxPerWindow`）放宽到 800ms；切到新 App（`pkg != currentPkg`）不降频；STATE 事件永远放行 |
| `SkipEngine.decide` | 每帧 `rules.filter { enabled && matchesPackage }` 新建列表，再 `mapNotNull` 建特征表 | 不再分配适用规则列表（先探测再直接遍历跳过）；特征表用预分配 `ArrayList` 构造 |
| `SkipAccessibilityService` 屏幕尺寸 | 每事件 `screenW to screenH` 分配 `Pair` | 直接读字段，仅首次/旋转后更新 |
| `SnapshotMapper.map` | `node.isClickable` 在子节点循环里每轮重算；容器按 64 扩容 | 循环外算一次 `childParentClickable`；容器按 128 预分配 |

为什么空闲期敢放宽到 800ms：此时引擎结论必然是 `WINDOW_EXPIRED` / `WINDOW_LIMIT`（都是 Idle），
抓树结果只进诊断统计；学习探针的窗口缓存本身是 1s（`WINDOW_CACHE_MS`），800ms 间隔仍能让缓存保持新鲜。
长列表滚动时每秒约 1.25 次整树映射，而不是 14 次。

## 二、App 启动、学习存储与界面重组

- `LearnStore.init`：主线程只 `ensureDefaultConfig()` + 读很小的 `learn_config.json` 并立刻 `publish()` 首帧；
  `candidates.tsv / learned.tsv / queue.tsv / module_status.json` 的整表读盘与 `writeStatus(force = true)` 挪到 IO 协程，
  冷启动不再在 `SkipperApp.onCreate` 里同步读四份文件 + 同步写 `status.json`。
- `LearnCoordinator.start()`：去掉重复的 `scope.launch { store.refresh() }`（init 已在 IO 加载）。
- `LearnUiState`：`currentPkg` 提到第一位——切 App 时 StateFlow 的 `equals` 第一项就返回 false，
  不再逐项比较最多 2000 条 candidates / learned 列表。
- `LearnStore.publish()`：5s 节流窗口内不再 `scope.launch { writeStatus() }`，切 App 不唤醒 IO 线程。
- `LearnCenterScreen`：`候选是否已学` 从「每行 `learned.any{...}`」O(40×2000) 改为 `remember(learned)` 哈希集合 O(1) 查；
  候选过滤结果、前 60 条已学、候选计数全部 `remember` 缓存。`HomeScreen` 候选计数同样 `remember`。

## 三、模块脚本 `bin/ygb`（WebUI 每 6 秒轮询 + 每次开关后刷新都会跑）

| 函数 | 旧实现 | 新实现 |
| --- | --- | --- |
| `count_valid` | `grep \| tr \| sed \| sed \| grep \| sort \| wc` 七段管道，每次都跑 5 份列表 | 单进程 `awk` 一次完成清洗、去重、计数 |
| `count_get` | `sed \| head \| tr` 三个进程 | 纯 shell `while read` 内建，零 fork |
| `count_cand` | `cut \| grep \| sort \| wc` | 单 `awk -F'\t'` 去重计数 |
| `count_queue` | `grep -vc \|\| echo 0` | 单 `awk`（空文件也稳定输出 0） |
| `config_bool` | `sed \| head` | 单 `awk` 取第一个 `"key":true/false` |
| `do_ui_status` 的 `diag` | `config_bool \| sed` | shell 内转换，省一次 fork |
| `do_ui_status` 的 `module_status.json` | 8 个字段各一次 `sed \| head`（约 16 进程） | 一次 `awk` 全取，仅输出安全字符供 `eval` 赋值 |

输出 JSON 字段与顺序完全不变（`tests/p0-learn.sh` 85 项全过）。按脚本外部命令调用点估算，`ui-status` 单次 fork 从约 55–60 次降到约 15 次；在 Linux 测试机上实测单次耗时 235ms → 121ms（约 1.95 倍），Android 上 fork 更贵，收益更大。

## 四、WebUI

- `render()` / `applyStatus()` 全部走差值写入：`setText`（按元素 id 缓存上次文本）、`setClass`、`setDisabled`、`setTitle`；
  `setSwitch` 先比 `classList.contains('on')` / `aria-checked` 再写。6 秒轮询状态没变时对 DOM 零写入（新增 S16 验证）。
- `boot()` 把「桥接回显 `echo YGB_READY`」「定位模块目录」「读 `module.prop` 版本号」合并成一次 exec（原来串行 3 次往返）；
  `bindUI()` 里单独的 `grep "^version="` 一并去掉（新增 S17 验证）。

## 五、版本与验证

- 模块 `v1.9.6` / `10099`；APK `0.4.5-m21` / versionCode 23；`service.sh` 的 `APP_VER` 对齐到 23，开机检测到模块更新会重装内置 APK；
  内置 `apk/yaoguangxiao-skip.apk` 同步为 m21；`updates/manifest.txt` 由 `tools/make_manifest.py` 重新生成。
- 回归：WebUI 69/69（新增 S16 差值写入、S17 启动合并探测）；JVM 57/57（新增「工作窗口过后内容事件放宽到低频抓树」）；
  APK 冒烟 12/12（versionCode 23 / 0.4.5-m21）；模块 P0 85/85。