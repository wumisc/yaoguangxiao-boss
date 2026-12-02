# WebUI「模块状态读取失败」修复（v1.8.7）

## 现场

KSU WebUI 弹「模块状态读取失败」，原始输出：

```text
sigmob.com	2	 sigmob sigmob
```

这不是状态 JSON，而是 `ygb learn-cand` 的候选行。说明当前 KSU 管理器的 `ksu.exec(CMD bundle)` 只回传了复合命令最后一段，整段状态、自定义规则、白名单、候选之间的 `__YGB_LIST__` / `__YGB_WHITE__` / `__YGB_CAND__` 分隔标记全部丢失。

## 根因

`refreshAll` 原来依赖一次复合命令：

```sh
ygb ui-status; echo __YGB_LIST__; ygb list; echo __YGB_WHITE__; ygb white; echo __YGB_CAND__; ygb learn-cand
```

同时 `applyStatus` 死认「最后一行非空文本」为 JSON。当 `exec` 只返回最后一段时：

- 拿不到任何分隔标记；
- 最后一行是候选域名，不是 JSON；
- 于是直接报「模块状态读取失败」。

另外桥接缓存只在输出包含 `YGB_` 时才记录通道，导致每次刷新都先试回调式 `ksu.exec` 并等 1.6 秒超时，再切到可用的 Promise 式通道。

## 修复

1. `refreshAll` 保留批量读取快路径；检测到任一分隔标记缺失，自动回退到逐条读取：
   - `ygb ui-status`
   - `ygb list`
   - `ygb white`
   - `ygb learn-cand`
2. `applyStatus` 不再取最后一行，而是从后往前扫描以 `{` 开头且包含 `"schema"` 的行，找到就解析。
3. `exec` 只要任一通道成功就缓存该通道，不再要求输出包含 `YGB_`；减少每次刷新固定 1.6 秒超时。
4. 新增 WebUI 靶场场景：模拟「复合命令只回传最后一段」，断言自动回退后规则数上屏、诊断条隐藏、候选正常渲染。

## 验证

- WebUI：**50/50**
- 模块 P0：**73/73**
- APK JVM：**53/53**
- APK 冒烟：**12/12**
- APK 靶场：**26/26**
- 装机靶场：**7/7**
- 旧学习器：**20/20**

APK 没有改动，仍是 `0.4.0-m15` / versionCode 18；本次只更新模块 `v1.8.7` / 10090 的 WebUI。
