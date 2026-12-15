# 姚广孝 BOSS v1.9.5 / APK 0.4.4-m20：开关跟手与滚动流畅

这一版不改规则、不改跳过判定，只处理「点开关慢半拍、页面滚动发涩」。
两个交付物都动了：模块 WebUI（`webroot/`）和配套 APK（`skipper/`）。

## 一、WebUI：开关点击即变，连点不丢

旧实现用全局 `busy` 做互斥：一次桥接要几百毫秒到两秒，这期间再点任何开关都会被
`guard()` 直接丢弃，看起来就是「点了没反应」。定时刷新回包时又会把乐观翻转的视觉
写成设备旧值，于是出现「toast 已关、开关还是金色」。

现在每个开关各自维护两个值：

- `want`：用户最后一次点击的意图；
- `have`：设备已确认的状态。

点击时立刻改视觉并把 `want` 指向目标，命令串行下发；命令在途时再点只更新 `want`，
当前命令结束后自动收敛到最终态。状态刷新只有在「没有待确认意图」时才回写，
所以开关不会回弹。命令在途给开关加 `pending` 类，只做旋钮呼吸，不改变位置。

涉及：`webroot/app.js` 的 `createSwitch()` / `initSwitches()`，总开关、增强、学习总开关
都改为 `switches.*.tap()`，不再走 `guard()`。

## 二、WebUI：自动刷新从 4 条命令降到 1 条

旧逻辑每 5 秒执行一条复合命令，串行跑 `ui-status`、`list`、`white`、`learn-cand`
四个 `ygb` 子进程，然后无条件 `innerHTML=''` 重建三个列表——即使内容一个字都没变，
滚动位置也会被重置，画面会闪一下。

现在拆成两条路径：

- `refreshStatus()`：只跑 `ui-status`，自动刷新每 6 秒一次；
- `refreshAll()`：状态 + 三个列表，只在启动、增删规则、导入/同步之后跑；
- `renderTags()` / `renderLearn()` 按原始文本做缓存，内容没变直接返回，不碰 DOM；
- 自动刷新在开关命令在途、手动操作在途、页面隐藏时跳过。

## 三、WebUI：降低合成开销

- 去掉 `.aurora` 的整页 `filter: blur(2px)`：大面积滤镜会让合成层每帧重算；
- `.glass` 的 `backdrop-filter` 从 `blur(18px) saturate(140%)` 降到 `blur(12px)`；
- `.switch` 不再声明不可插值的 `background` 过渡，改为 `border-color` / `transform`，
  旋钮过渡压到 180ms，并补 `:active` 缩放、`touch-action: manipulation`；
- 同一条 toast 600ms 内只弹一次；不再同时调 `ksu.toast`，避免原生与页内两层提示；
- 适配 `prefers-reduced-motion: reduce`。

## 四、APK：把重组关回各自的页面

旧 `AppRoot` 在根部收集设置，在首页分支读 `now`、`hits`、`stats`。Compose 的重组
作用域是 `AppRoot` 本身，于是：设置改一项、记一条命中、诊断每秒跳数、首页 5 秒时钟，
都会让整棵树（包括底部液态玻璃导航栏）重画。

现在拆成 `HomeRoute` / `RulesRoute` / `LogRoute` / `SettingsRoute` / `DebugRoute` /
`LearnRoute`，各自收集自己用得到的状态：

- 首页 5 秒时钟只在 `Header` 内部走，只有 `alive` 真正翻转时才改变状态；
- 诊断数据以 `State<RuntimeStats>` 传进 `DiagnosticsCard`，每秒只重组这张卡；
- `hits` 的今日/本周计数用 `remember(hits)`，不再每次重组全表扫；
- 记录页从 `Column + verticalScroll` 改为 `LazyColumn`，最多 300 条也只组合屏幕内的行；
- 观测卡的 `groupBy` 用 `remember(hits)` 缓存；
- `SettingsStore.edit()` 值没变直接返回，只把变化的 key 写进 SharedPreferences；
- `MainActivity` 的主题状态改用 `collectAsStateWithLifecycle()`，后台不做无谓重组。

## 五、验证

- WebUI 靶场：64/64（新增 S14 慢桥接连点不丢、S15 内容不变不重建列表）
- JVM 单测：56/56
- APK 冒烟：12/12（`0.4.4-m20` / versionCode 22）
- 模块 P0：85/85

## 六、安装

1. 模块：KSU 里刷新 v1.9.5，重启一次；
2. APK：覆盖安装 0.4.4-m20，确认无障碍服务仍在；
3. 打开 WebUI，快速连点总开关三次，最终状态应与最后一次点击一致；
4. 记录页往下滚，卡片应按需出现，不再进页面就卡一下。