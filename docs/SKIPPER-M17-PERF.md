# 姚广孝 BOSS v1.8.9 / APK 0.4.2-m17

本轮只做**优化代码、功耗、稳定性**，不改变原有跳过策略和界面功能。

## 一、代码/功耗优化

### 引擎打分

- `SkipEngine` 在每次事件里只构造一次 `NodeFeatures`，把 `Labels.normalize`、`Labels.viewId`、小写化、尺寸和中心点都只算一次。
- 旧实现里同一个节点会被每条规则重复清洗/读取；热门规则下这是成倍的字符串分配。
- 先筛掉 `!clickable && !clickableAncestor`、宽度/高度为 0 的节点，再进入规则匹配。这类节点任何规则都不可能命中，属于纯浪费。
- `Scoring` 对外保留单节点入口，原有 JVM 靶场仍可直接调用；判定结果不变。

### 页面状态收集

- `Settings` 留在 `AppRoot` 顶层，因为所有页面都要用。
- `connected` / `aliveAt` / `hits` / `stats` / `learn` 下放到首页分支；`userRules`、`suggestions` 下放到规则页；`hits` 下放到记录页；`learn` 下放到设置页；`debugLines` 只在调试页收集。
- 这样停在规则页/设置页时，首页的诊断统计、命中记录、学习状态不会每秒把 `AppRoot` 整棵树重组一遍。
- 首页的 5 秒时钟也只在首页可见时运行；切到其他页立即停止。

### 诊断与心跳

- `RuntimeStatsStore.onVerdict` / `onRootNull` 不再每次强制发布，统一受 1 秒刷新间隔约束；避免每个无障碍事件都触发一次 Compose 状态更新。
- 服务心跳保持 10 秒；学习心跳亮屏 15 秒、熄屏 60 秒；前台时钟 5 秒且只在 `RESUMED` 运行。
- 命中记录、建议写盘仍是单线程 IO + 去抖，不占无障碍主线程。

## 二、稳定性优化

- `LearnCoordinator` 的 `FileObserver.onEvent` 外层 `runCatching`：坏文件、并发写、ROM 的 FileObserver 异常不再有机会带崩进程。
- `FileObserver.startWatching()` 也包了异常保护；监听失败只是学习联动不可用，不影响主流程。
- `LearnCoordinator.windows` 保持 `ConcurrentHashMap`，`lastExternalPkg` 保持 `@Volatile`，并在切换 App 时立即刷新窗口缓存，避免学习页读到上一个 App 的旧节点。
- `LearnStore.config`、`lastError` 继续 `@Volatile`；状态写盘使用临时文件 + 原子替换。
- `SkipAccessibilityService.onAccessibilityEvent` 外层异常保护继续保留；坏节点/第三方 ROM 抛异常不会停掉整个无障碍服务。

## 三、验证

- JVM 测试 54/54
- WebUI 测试 53/53
- P0 靶场 73/73
- APK 冒烟 12/12
- APK 靶场 26/26
- 装机靶场 7/7

真实设备上的功耗曲线没有仪器测量；本轮验证的是「减少主线程重复计算、减少无意义状态发布、减少后台收集」这些结构性改动。

## 四、产物

- APK：`0.4.2-m17` / versionCode 20 / minSdk 33 / targetSdk 37
- 模块：`v1.8.9` / versionCode 10092
- 模块要求 App 版本：20
