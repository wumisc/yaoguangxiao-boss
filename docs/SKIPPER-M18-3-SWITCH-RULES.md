# 姚广孝 BOSS v1.9.3 / APK 0.4.2-m17

## 学习总开关为什么会被“默认开启”顶回去

v1.9.1 让 `ui-status` 优先读 App 的 `learn_config.json`。App 首次启动时会写入默认 `learnEnabled: true`；如果 WebUI 先关、App 后启动，模块的 `state/learn_master=0` 就会被 App 的默认 true 覆盖，表现为“点了关、刷新又开”。

v1.9.3 改成：

- `state/learn_master` 是 WebUI 写下的明确意图，优先于 App 配置；
- App 配置只有在模块写入 `state/learn_master.seed` 之后又被修改（即 APK 用户改过）才反过来生效；
- `service.sh` 在开机安装完 APK 后补种 `learn_config.json`，赶在 App 首次启动之前写入模块侧的值，避免默认 true 抢先落盘；
- `ui-status` 每次读取前补种缺失配置；App 旧配置里的 true 不会再把已关的总开关顶回开启。

## 开关点击即时反馈

- 广告拦截总开关、强力模式、学习总开关都在点击瞬间先切 `.on` / `aria-checked`，再等桥接命令返回。
- 命令失败会把视觉和状态回滚，并提示错误；不会出现“toast 已关、开关仍金色”的窗口。
- 学习区仍然只有总开关，子开关保持移除。

## 日志：改为复制到剪贴板

- 快捷操作「复制日志」拉取最近 60 行，优先 `navigator.clipboard`，失败回退 `execCommand('copy')`，再失败展开日志卡供长按全选。
- 日志卡改为只读 `textarea`，避免 `<pre>` 在 KSU WebView 里无法选中。
- `ygb` 补写开关、规则生成、挂载、增删自定义规则/白名单等审计记录；`logs` 命令在没有记录时返回明确占位，不再空白。

## 公共规则同步与颗粒度

按 2026-12-03 公共源重建 `lists/boost.txt`，统一为 **hosts 可执行的精确域名**：

| 来源 | 条数 |
| --- | ---: |
| anti-AD 精选（仍存在于最新清单） | 4459 |
| AdGuard Chinese Filter · adservers + firstparty | 226 |
| AdAway 官方 hosts | 6363 |
| AdBlock Hosts Lite（国内合并规则） | 7742 |
| SM 2.9 长尾 | 2856 |
| 广告 SDK 直补 | 4 |
| **增强合计** | **21650** |

- 只保留 `example.com` / `ad.example.com` 这种精确 hostname；不写正则、不写 URL path、不写通配符。
- 公共源里的子域保持原样，不把 `ad.foo.com` 擅自提升为 `foo.com`；`hosts` 不会自动匹配子域，提升会扩大误杀面。
- 统一剔除与 `base.txt` / `white.txt` 重复项；自动跳过 `.gov.cn` / `.edu.cn`、`passport.*` / `login.*` / `config.*` 等登录、支付、运营商认证入口。
- 新增 `tools/sync_rules.py`，后续可按同一规则重复生成，不再手工拼表。

最终：精选 251 + 增强 21650 = **21901 条生效域名**，hosts 43810 行。

## 测试与版本

- P0：85/85
- WebUI：55/55
- 模块：`v1.9.3` / `10096`
- 内置 APK：`0.4.2-m17` / `20`（本版未改 APK 原生代码）
- KSU：4.2.0
