# 姚广孝 BOSS v1.9.1 / APK 0.4.2-m17

## 问题

「姚广孝学习总开关」在 App 未启动、`/data/data/com.wumisc.skipper/files/learn` 还没创建时，点关闭只执行 `set_config_bool`。该函数发现目录不存在会直接 `ERR`，WebUI 收到失败后保持原状态，所以总开关永远停在默认开启。

## 修复

- 模块侧新增 `state/learn_master`，写入 `0/1`，作为 App 还没产出 `learn_config.json` 时的兜底状态；App 数据目录不存在也能关、也能开。
- `ui-status` 的 `learnEnabled` 优先读 App 配置，配置不存在时才读模块状态，避免 APK 和 WebUI 两边打架。
- App 已安装但还没启动时，`learn-master-off` 会自动创建 `files/learn`（属主沿用 App 数据目录）并写入 `learn_config.json`，App 首次启动读到的是 `learnEnabled:false`。
- `write_learn_config` 会优先使用模块状态，避免补配置时又把开关写回 `true`。
- WebUI 仍是 v1.9.0 的简版学习区：只有总开关，关闭显示「关」、开启显示「开」，点击后先乐观更新再刷新。

## 测试

- P0 靶场：81/81（新增无 App 数据目录、App 已装未启动两组用例）
- WebUI：52/52
- APK 未改原生代码，仍为 `0.4.2-m17 / 20`

## 版本

- 模块：`v1.9.1` / `10094`
- 内置 APK：`0.4.2-m17` / versionCode 20
