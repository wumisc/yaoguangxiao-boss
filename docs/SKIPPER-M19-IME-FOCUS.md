# 姚广孝 BOSS v1.9.4 / APK 0.4.3-m19：输入法焦点保护

## 现象

闲鱼改收货地址，点输入框后键盘立刻自己收回，再点也一样，根本打不开输入法。

## 先排除 hosts

- `goofish.com` 及闲鱼子域没有出现在 `base.txt` / `boost.txt` / `white.txt` / `build/hosts` 的任何一行。
- 增强包里只保留了 `taobao.com` / `alicdn.com` 的广告统计子域（`adash*`、`gma.alicdn.com` 等），不含闲鱼的页面、接口或地址簿域名。
- 结论：不是 hosts 拦截。也不应该把 `goofish.com` 主域加进规则——那会直接弄坏闲鱼。

## 根因

跳广告的无障碍服务在每次窗口内容变化时都会抓一遍节点树。输入法弹出时：

1. 事件包名会变成输入法包名，键盘窗口本身也会作为 `TYPE_INPUT_METHOD` 出现在窗口列表里；
2. 闲鱼改地址页是 Flutter/WebView 容器，无障碍树被反复读取会重建语义节点，输入框丢焦点；
3. 焦点一丢，系统就收起输入法，于是表现为“点一下键盘就没了”。

旧版 `Safety` 只挡了 `com.android.inputmethod`（AOSP 输入法），第三方输入法和 `TYPE_INPUT_METHOD` 窗口都没挡；引擎也没有“输入框正在输入”的概念。

## 修法（两层）

平台层 `SkipAccessibilityService`：

- 启动和配置变化时缓存 `InputMethodManager.enabledInputMethodList` 的包名；
- 事件入口先判断 `isImeScene(pkg)`：包名命中输入法，或 `windows` 里存在 `TYPE_INPUT_METHOD` 窗口，直接 return——不抓树、不学习、不点击。

引擎层：

- `UiNode` 增加 `focused` / `editable`，`SnapshotMapper` 从 `AccessibilityNodeInfo` 读取；
- `SkipEngine.decide` 发现任意 `focused && editable` 节点时返回 `IdleReason.FOCUSED_INPUT`，整窗不动作；
- 诊断文案补「输入框正在输入，整窗暂停」。

## 验收

- JVM 测试 56/56，新增「有输入框聚焦时整窗不点」「输入框未聚焦时不影响跳过」；
- APK 冒烟 12/12，`0.4.3-m19` / versionCode 21；
- 模块 P0 85/85（连跑三次稳定），WebUI 55/55。

## 真机验证建议

1. 装 0.4.3-m19，确认无障碍服务已启用；
2. 闲鱼 → 我的 → 收货地址 → 新增/编辑，点输入框，键盘应保持弹出；
3. 若仍复现，先在 APK 里关掉「跳过」总开关再试：关掉后正常，说明还有别的点击路径；关掉后仍异常，则是闲鱼/系统输入法自身问题，可在诊断页看是否有 `FOCUSED_INPUT` 记录。
