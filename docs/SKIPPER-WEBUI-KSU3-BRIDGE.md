# v1.9.9 · WebUI 桥接适配 KernelSU 3.x（mui）

## 现象

在 KernelSU 3.x 管理器（页面 `https://mui.kernelsu.org/index.html`）打开模块 WebUI 时：

```
未能连接模块
原因：桥接无回显

window.ksu: 存在
可用方法: enableEdgeToEdge, exec, exit, fullScreen, getPackagesInfo, io, listPackages, moduleInfo, pm, spawn, toast
页面: https://mui.kernelsu.org/index.html
尝试链: ksu.exec(cmd, cb) -> 超时
当前通道: ksu.exec(cmd)
```

## 根因

新版管理器（`WebViewInterface.kt`，KernelSU 自 v1.0.5 起就是这个签名）的原生接口是：

```kotlin
@JavascriptInterface fun exec(cmd: String): String                // 同步，只回最后一行
@JavascriptInterface fun exec(cmd: String, callbackFunc: String)  // 2 参：第 2 个仍是回调函数「名字」
@JavascriptInterface fun exec(cmd: String, options: String?, callbackFunc: String) // 3 参：正路
```

- 官方调用方式是 `ksu.exec(cmd, '{"cwd":...}', '全局回调函数名')`：原生层同步执行命令，结束后用
  `evaluateJavascript("(function(){ try { <callbackFunc>(code, stdout, stderr) } ... })()")` 回调。
- 旧版 app.js 把 JS `function` 当回调传进第 2 个参数：它被转成源码字符串拼进上面的 eval，
  变成 `function (errno, ...){...}(0, "...", "...")` 语法错误，回调永远不来 → 1600ms 后超时。
- 旧策略表接着走 `ksu.exec(cmd)` 单参：它同步返回字符串，但底层是 libsu `ShellUtils.fastCmd`，
  **只返回输出的最后一行**。探针命令输出是 `YGB_READY` / `YGB_DIR=...` / `YGB_VER=...` 三行，
  单参只拿到 `YGB_VER=v1.9.9`，找不到 `YGB_READY` → 报「桥接无回显」。
- 就算过了探测，单参版拿复合命令 `ui-status; echo __YGB_LIST__; ...` 也只回最后一行，
  列表回退逐条读取后仍只剩一条候选，属于静默错数据，不能将就。

## 修复（`姚广孝BOSS/webroot/app.js`）

1. **首选通道改成三参命名回调**：`ksu.exec(cmd, '{}', name)`。
   调用前在 `window[name]` 挂全局回调，收到 `(errno, stdout, stderr)` 后拼成完整输出并
   `delete window[name]`；超时也会清理。返回 Promise 的分支（忽略多余参数直接返回 Promise）
   同样兼容；若调用同步返回了字符串，说明命中了单参同步版，直接判失败并继续下一通道。
2. **彻底拒绝「同步返回字符串」**：`attempt()` 不再把同步字符串当成功（只认命名/函数回调、
   Promise、带 `stdout/output` 字段的对象）。单参同步版只回最后一行，宁可报错也不上屏半截数据。
3. **策略表顺序**：
   `ksu.exec(cmd, opts, cbName)` → `ksu.exec(cmd, cb)`（老分支函数回调）→
   `ksu.execCommand(cmd, cb)` → `ksu.shell(cmd)` → `ksu.run(cmd)` → `ksu.exec(cmd) Promise`。
   后面 5 个备用通道只给 1.2 秒窗口，主通道默认 8 秒；耗时命令调用处单独放宽
   （打开/关闭/强力模式/增删规则/重载 20s，同步学习 20s，导入 15s，更新 60s；开机探测与默认同为 8s）。
4. **诊断更清楚**：每个失败通道都记一条 `标签 -> 原因`（超时/无某方法/只回同步单行…），
   错误条上的「尝试链」可直接看出卡在哪一环。

## 验证

- `node tests/webui/test.js`：94 PASS / 0 FAIL。新增
  - S20：模拟 KernelSU 3.x 真机桥（只有三参命名回调可用；单参只回最后一行；2 参传函数不回调）
    → 启动成功、规则数/候选完整上屏、诊断条隐藏、全程没走单参同步、回调全局函数已清理、
    点击总开关走同一桥成功。
  - S21：只有同步单参 `ksu.exec(cmd)` 的桥 → 不冒充连接成功、状态胶囊显示失败、
    不把最后一行当状态上屏、诊断给出「所有桥接方式均不可用」。
- `bash tests/p0-learn.sh`：93 PASS / 0 FAIL（版本号断言更新为 v1.9.9 / 10102）。
- 老式 2 参函数回调、Promise 式桥接、无桥接、脏数据等原有场景全部保留并通过。

## 版本

- 模块 `v1.9.9`（versionCode 10102），`updates/manifest.txt` 同步重生成。
- APK 未改动，仍是 `0.4.7-m23`（versionCode 25）。
