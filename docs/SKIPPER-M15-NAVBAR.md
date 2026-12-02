# m15：姚广孝升级液态玻璃导航栏

> APK `0.4.0-m15` / versionCode `18`；首次发布模块 `v1.8.6` / `10089`。后续 `v1.8.7` / `10090` 仅修复 WebUI 状态读取，APK 未变。
> 导航库：`liquid-glass-navbar` `1.1.3`，仓库 `https://github.com/wumisc/liquid-glass-navbar`。

## 一、改了什么

原来的底部导航是通栏不透明 Row + 文字下划线。m15 换成 `LiquidGlassNavBar`：

- 悬浮胶囊，左右各 24dp 边距、底部 12dp 边距；
- 背景实时模糊 + 边缘折射 + 很淡的色散，渲染失败时用 `tint` 实底兜底；
- 选中胶囊用前后缘双弹簧，切换时先探出、后收拢；
- 四个 Tab 保留图标 + 文字：首页 / 规则 / 记录 / 设置；
- 选中态用 `Gold`，未选中降到 55%–62% 透明度；
- 默认开启 OLED 防烧屏微移（45 秒上下 1dp），可随库关闭；
- 内容区底部留 96dp，避免列表最后一行被胶囊盖住。

## 二、接入方式

`settings.gradle.kts` 增加 JitPack：

```kotlin
repositories {
    google()
    mavenCentral()
    maven { url = uri("https://jitpack.io") }
}
```

`app/build.gradle.kts` 的 `androidMain` 增加：

```kotlin
implementation("com.github.wumisc:liquid-glass-navbar:1.1.3")
implementation(compose.materialIconsExtended)
```

`AppRoot.kt` 用 `LiquidGlassNavBar`，并传入 `GlassStyle.Default.copy(...)` 与自定义 `tabContent`：

```kotlin
LiquidGlassNavBar(
    items = NAV_ITEMS,
    selectedIndex = tab,
    onItemSelected = { tab = it },
    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 12.dp),
    style = GlassStyle.Default.copy(
        height = 66.dp,
        cornerRadius = 33.dp,
        horizontalPadding = 24.dp,
        tint = Color.White.copy(alpha = 0.55f),
        indicatorColor = Gold.copy(alpha = 0.22f),
        indicatorCornerRadius = 24.dp,
    ),
    tabContent = { _, item, selected -> /* Icon + 文字 */ },
)
```

## 三、minSdk 变更

`liquid-glass-navbar` 1.1.3 的 AAR manifest 声明 `minSdk 33`，因此 APK 的 `minSdk` 从 `29` 提升到 `33`：

- Android 13（API 33）及以上可安装；
- Android 12 及以下不再支持，安装会失败；
- 这是库的硬要求，不是本轮额外限制。

如果必须保留 Android 12，需要把库源码内嵌并自行降级/兜底 shader，工作量另算。

## 四、测试

- 模块 P0：**73/73**
- KSU WebUI：**46/46**
- APK JVM：**53/53**
- APK 冒烟：**12/12**（新增 minSdk 33 断言）
- APK 靶场：**26/26**
- 装机靶场：**7/7**
- 旧学习器：**20/20**
- APK badging：`versionCode=18` / `versionName=0.4.0-m15` / `minSdkVersion=33` / 无 `INTERNET` / 无 `QUERY_ALL_PACKAGES`

## 五、未闭环

- 未在真实 Android 13+ 设备上确认液态玻璃的实际 GPU 折射效果；构建与静态断言已通过。
- Compose 的 `materialIconsExtended` 仍有 deprecation 警告，但当前版本可用；后续可迁 Material Symbols。
- 模块完整 109 项沙盒测试仍受 VM 无 mount 权限限制。
