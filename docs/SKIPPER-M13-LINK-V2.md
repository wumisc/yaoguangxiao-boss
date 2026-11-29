# 姚广孝 m13：模块 ↔ App ↔ KSU WebUI 联动 v2

> 版本：模块 `v1.8.4` / `10087`，APK `0.3.2-m13` / `16`
> 目标：把原来的“文件碰运气”改成“有心跳、有回执、有事务、有一键同步”的联动。

## 1. 旧联动的问题

1. `appReady` 只看 `status.json` 是否存在。App 被杀掉后文件还在，WebUI 仍以为引擎就绪。
2. `learn_request.json` 写下去后没人确认 App 是否真的消费，按钮容易连点。
3. `import-learn` 直接往 `learned.txt` 追加，写到一半失败会留下半套规则。
4. 导入失败也会刷新 `lastImportAt`，App 把失败当成功展示。
5. WebUI 刷新要跑 4 次 `exec`，状态、列表、候选可能来自不同时刻。
6. `boot()` 重试时重复绑定学习按钮，可能一次点击下发多条命令。
7. `autoApply` 模块从未回写，App 端永远是 false。

## 2. 新契约（schema/link = 2）

### App → 模块：`status.json`

新增：

- `link: 2`
- `heartbeatAt`：15 秒心跳，模块据此判断 App 是否还活着
- `lastRequestNonce` / `lastRequestAt` / `lastRequestResult`
- `lastRequestResult` 形如 `learn_now:accepted`、`learn_now:no-target`

### 模块 → App：`module_status.json`

新增：

- `link: 2`
- `ok`：本次导入是否成功
- `lastAttemptAt`：每次尝试时间
- `autoApply`：模块是否开启自动写入
- `lastImportAt`：只在成功时更新，失败保留上一次成功时间

## 3. 模块侧改动

- `ygb ui-status` 增加 `appFresh/appAge/appAt/appRunning/appVersion/reqPending/lastImportOk/lastAttemptAt/moduleAutoApply`。
- `appReady = status.json 新鲜（≤90s）且 App 进程存在`，不再只看文件。
- `import-learn` 改成 staged merge：先写 `learned.txt.new`，校验、去重、限 2000，最后一次 `mv`；失败不碰原文件，并留 `state/backup/`。
- `import-learn` 失败写 `ok=false`，保留 `lastImportAt`；成功才更新成功时间和 `state/last_import_at`。
- 新增 `ygb sync-learn`：同步配置 + 导入 + 强制重建/挂载 hosts，供 WebUI「同步并应用」。
- `learn_request.json` 升到 schema 2，带 `link` 和 `nonce`。
- `write_module_status` 不再硬编码版本，从 `module.prop` 读取。

## 4. APK 侧改动

- `LearnStore` 增加 15 秒心跳、请求回执 `markRequest()`；`status.json` 写 `heartbeatAt` 和请求结果。
- `LearnCoordinator` 启动心跳协程；消费 `learn_request.json` 后回写 `accepted/no-target/unsupported`。
- `ModuleStatus` 解析 `schema/ok/lastAttemptAt/autoApply`。
- 「姚广孝学习」页展示“上次成功导入 / 上次同步失败 / 自动应用开关”。
- 首页「姚广孝学习」卡在模块同步失败时用警示色。

## 5. KSU WebUI 改动

- `refreshAll` 改成单次 bundle：一次 `exec` 拿状态、自定义、白名单、候选，减少桥接往返和状态漂移。
- 5 秒自动刷新，页面隐藏、操作中、已有刷新在跑时跳过。
- 「学习当前 App」在请求待处理时禁用，避免连点。
- 新增「仅导入」和「同步并应用」两个按钮，分别对应 `import-learn` 和 `sync-learn`。
- 学习提示增加 App 心跳、请求待处理、上次同步失败、模块自动应用状态。
- 修复 `boot()` 重试重复绑定监听器。
- 自动学习卡标题改为「姚广孝学习」。

## 6. 本轮测试结果

| 靶场 | 结果 |
| --- | --- |
| 模块 P0（含新增联动 v2 断言） | 61 / 61 |
| WebUI 桥接（含 bundle、请求待处理、一键同步） | 35 / 35 |
| APK JVM | 52 / 52 |
| APK 冒烟 | 11 / 11 |
| APK 静态权限/装机靶场 | 26 / 26 |
| 模块内置 APK 安装链路 | 7 / 7 |
| 旧学习器 | 20 / 20 |

## 7. 仍未闭环

- KSU 沙盒真机点击验证仍未做：需要在真机/模拟器装 `姚广孝跳过_v0.3.2-m13.apk` + `姚广孝BOSS_v1.8.4.zip`，确认 WebUI 心跳、学习请求回执、一键同步在 KSU 管理器里实际可见。
- 快手迁移后未复测。
- 模块完整 109 项沙盒测试仍受 VM 无 mount 权限限制，本轮只跑可执行的 P0/WebUI/学习器/APK 靶场。
