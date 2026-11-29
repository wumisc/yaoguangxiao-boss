# m14：姚广孝学习总开关 + 姚广孝诊断

> APK `0.3.3-m14` / versionCode `17`；模块 `v1.8.5` / versionCode `10088`。
> 目标：把“学习”和“诊断”从始终开启改成用户可控、App 与模块共享的两个开关。

## 一、开关语义

| 开关 | 关掉后会发生什么 | 不会影响什么 |
| --- | --- | --- |
| **姚广孝学习**（总开关） | App 不跑 L0/L1 探针、不确认新候选、不接受手动学习请求；模块不导入新域名、不自动应用新规则 | 已有 `learned.txt`、已有 hosts 规则、广告拦截本身继续生效 |
| **姚广孝诊断** | App 不统计事件数/状态事件/内容事件、不记录节点数/未命中原因/节流；主页诊断卡只显示“诊断已关闭” | 无障碍服务、跳过引擎、学习开关互不影响；模块保留必要运行日志 |

默认值均为 **开**，与 m13 行为一致，升级后不会突然停掉已有学习。

## 二、共享契约

两个字段写入 App 的 `learn_config.json`：

```json
{
  "schema": 2,
  "link": 2,
  "learnEnabled": true,
  "diag": true,
  "probe": true,
  "deep": false,
  "autoImport": true,
  "autoApply": false,
  "deepMaxPerDay": 1,
  "thermalLimit": 2,
  "updatedAt": 1764360000
}
```

- App `LearnConfig` / `LearnStore` 读写这两个字段；旧配置缺字段时默认 `true`。
- 模块 `ygb` 的 `config_bool` 读取同一文件；`write_learn_config()` 会保留已有的 `learnEnabled` / `diag`，只刷新 probe/deep/import/apply。
- App 写文件后由 `LearnStore` 的 `FileObserver` 重载；WebUI 命令写文件后 App 同样实时生效，无需重启。

## 三、入口

### APK

1. **设置 → 姚广孝功能**：两个 Switch。
2. **姚广孝学习页 → 总开关**：两个 Switch + 总开关关闭提示。
3. 首页学习卡在总开关关闭时显示“学习总开关已关 · 只保留已有结果”。
4. 首页诊断卡在诊断关闭时显示“诊断已关闭”，不再展示统计数字。

### KSU WebUI

`姚广孝学习` 卡片顶部新增两个开关：

- `learnMasterToggle` → `ygb learn-master-off` / `learn-master-on`
- `diagToggle` → `ygb diag-off` / `diag-on`

总开关关闭时，探针/深度/自动学习/学习当前 App/仅导入/同步并应用全部禁用，并显示“总开关 关 · 诊断 开/关”。

### 命令行

```sh
su -c 'ygb learn-master-off'   # 关学习总开关
su -c 'ygb learn-master-on'    # 开学习总开关
su -c 'ygb diag-off'           # 关诊断
su -c 'ygb diag-on'            # 开诊断
su -c 'ygb status'             # 查看两个开关状态
su -c 'ygb ui-status'          # WebUI 读取 learnEnabled / diag
```

## 四、门控点

| 位置 | 行为 |
| --- | --- |
| `LearnCoordinator.onWindow` | 总开关关时直接返回，不更新窗口、不跑探针 |
| `LearnStore.record/enqueue` | 总开关关时拒绝新候选/队列写入 |
| `LearnCoordinator.learnNow` | 总开关关时返回 false；请求回执写 `disabled` |
| `ygb learn_now` | 总开关关时报错，不写 `learn_request.json` |
| `ygb import-learn` / `sync-learn` | 总开关关时报错，不碰 `learned.txt`、不重建 hosts |
| `service.sh` 开机自动导入 | 走同一个 `import-learn`，总开关关时自然跳过 |
| `SkipAccessibilityService` | 诊断关时不调用 `stats.onEvent/onNodes/onVerdict/onThrottle/onRootNull` |
| `RuntimeStatsStore.reset` | App 内关闭诊断时清空统计，重新打开从零开始 |

## 五、测试

- 模块 P0：**73/73**，新增默认字段、关闭/打开学习总开关、关闭/打开诊断、关闭时 `import-learn` 拒绝且不写 `learned.txt`、`status` 展示。
- KSU WebUI：**46/46**，新增总开关关闭时探针/深度/学习/导入/同步禁用、下发 `learn-master-on`、诊断关闭与下发 `diag-on`。
- APK JVM：**53/53**，新增默认开关与独立关闭断言。
- APK 冒烟：**11/11**；APK 靶场：**26/26**；装机靶场：**7/7**；旧学习器：**20/20**。
- 产物：APK `0.3.3-m14`（versionCode 17），模块 `v1.8.5`（versionCode 10088）。

## 六、未闭环

- 未在真实 KSU 设备上点击验证 WebUI 两个开关的即时联动；逻辑与靶场已通过。
- 模块完整 109 项沙盒测试仍受当前 VM 无 mount 权限限制。
- `applicationId` 仍是 `com.wumisc.skipper`，未迁移到 `io.github.wumisc`。
