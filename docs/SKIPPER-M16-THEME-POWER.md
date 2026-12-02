# 姚广孝 BOSS v1.8.8 / APK 0.4.1-m16

本轮两件事：**深色/浅色跟随系统**、**功耗与稳定性优化**。

## 一、深色/浅色跟随系统

### KSU WebUI

- `webroot/index.html` 头部增加 `color-scheme: dark light`，并在样式加载前读取 `matchMedia('(prefers-color-scheme: dark)')`，立即给 `<html>` 写入 `data-theme`，避免启动白闪。
- 监听 `matchMedia` 的 `change` 事件，系统切换深色/浅色时实时更新，不需要重开 WebUI。
- `webroot/style.css` 改为 CSS 变量双主题：
  - 默认 `:root` 是深色变量；
  - `:root[data-theme="light"]` 覆盖米白背景、深色文字、浅色玻璃卡、浅色输入框/日志/标签；
  - `body`、玻璃卡、按钮、输入框、日志、标签、错误条、Toast、Aurora 光晕都消费变量。
- 原有 `--bg`、`--text`、`--gold` 等变量名保留，第三方主题片段不容易被破坏。

### APK

- 原有 `themeMode` 三档不变：`0` 跟随系统、`1` 浅色、`2` 深色，默认跟随系统。
- `AndroidManifest.xml` 的 `configChanges` 去掉 `uiMode`，系统深浅色变化时 Activity 正常重建，Compose 主题跟着系统走。
- `res/values/styles.xml` 启动窗口背景改为白色；新建 `res/values-night/styles.xml`，夜间启动窗口背景为黑色，避免深色模式启动白闪。
- `MainActivity` 增加 `SideEffect`，按当前 `dark` 设置 `isAppearanceLightStatusBars` / `isAppearanceLightNavigationBars`，状态栏和导航栏图标在浅色背景时变深、深色背景时变浅。

## 二、功耗优化

| 位置 | 改动 | 目的 |
| --- | --- | --- |
| `SkipAccessibilityService` | 内容事件先调用 `SkipSession.canHandle()` 预检，70ms 内直接返回，不再抓整棵无障碍树 | 高频 `TYPE_WINDOW_CONTENT_CHANGED` 不再先映射几百个节点再丢弃 |
| `SkipAccessibilityService` | 日志改为 `dbg { ... }` 懒构造 | debug 关闭时不再拼接字符串 |
| `SkipAccessibilityService` | `EngineConfig` 缓存，连接/配置变化时才重建；屏幕尺寸同样缓存 | 每个事件少读配置、少查 `resources.displayMetrics` |
| `RuleStore` | `activeRules` 按“设置 + 用户规则引用”缓存 | 不再每条事件 `filter` 三组内置规则并拼新 List |
| `LearnCoordinator` | 心跳自适应：亮屏 15 秒、熄屏 60 秒；窗口节点缓存最多 1 秒更新一次 | 减少 IO 线程唤醒和窗口遍历 |
| `LearnStore` | 电池/热状态缓存 30 秒；App 版本号缓存 | 不再每次 `publish` 都注册 sticky battery receiver / 查 `PowerManager` |
| `HitStore` | 命中记录落盘移到单线程 IO；文件超过 64KB 重写最近 300 条 | 无障碍主线程不写文件，文件不无限增长 |
| `SuggestStore` | 整文件写改为 800ms 去抖合并 | 同一波内容事件不再反复整文件写 |
| `AppRoot` | 前台时钟 5 秒刷新，`repeatOnLifecycle(RESUMED)`，退后台即停 | 减少无意义重组和后台唤醒 |
| `SkipAccessibilityService` | 服务心跳 10 秒 | 在线的 UI 感知仍及时，唤醒次数减半 |

## 三、稳定性优化

- `onAccessibilityEvent` 外层统一 `try/catch Exception`：坏节点、ROM 抛异常不再带崩无障碍服务。
- `LearnCoordinator.windows` 改 `ConcurrentHashMap`，`lastExternalPkg` 加 `@Volatile`：修掉主线程更新窗口、IO 线程读取缓存的数据竞争。
- `LearnStore.config`、`lastError` 加 `@Volatile`：跨线程读取配置和错误信息不会读到半更新状态。
- `LearnStore.writeStatus` 使用临时文件 + 原子替换，状态文件不会写一半。
- `SuggestStore` 修正去抖循环的调度竞态；`HitStore` 修正最近记录排序。
- 数据库/状态文件损坏时按空处理，不阻塞主流程。

## 四、验证

- APK 冒烟 12/12
- APK 靶场 26/26
- 装机靶场 7/7
- JVM 测试 54/54
- WebUI 测试 53/53
- P0 靶场 73/73

真机上的系统主题切换、WebView `prefers-color-scheme`、状态栏图标明暗仍需在 Android 13+ 设备上确认；当前构建机没有在线 adb/模拟器。模块完整沙盒测试仍受构建机无 mount 权限限制。

## 五、产物

- APK：`0.4.1-m16` / versionCode 19 / minSdk 33 / targetSdk 37
- 模块：`v1.8.8` / versionCode 10091
- 模块要求 App 版本：19
