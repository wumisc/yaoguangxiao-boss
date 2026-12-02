# 姚广孝 BOSS v1.9.2 / APK 0.4.2-m17

## 日志改成剪贴板

「快捷操作」里的「查看日志」改为「复制日志」，点击后：

1. 展开日志卡，显示最近 60 行。
2. 优先调用 `navigator.clipboard.writeText` 写入剪贴板。
3. 部分 KSU WebView 不支持 Clipboard API，回退到隐藏 textarea + `document.execCommand('copy')`。
4. 两种都失败时保留展开的 textarea 并自动选中，长按即可复制。

页面启动时会预取一次日志缓存；点击复制先复制缓存，再后台刷新，避免异步 `exec` 返回后丢掉浏览器的剪贴板手势。

日志卡里另有一个「复制到剪贴板」按钮，复制的就是当前展开内容。

## 测试

- P0 靶场：81/81
- WebUI：55/55（新增 S12 剪贴板、S13 execCommand 回退）
- APK 未改原生代码，仍为 `0.4.2-m17 / 20`

## 版本

- 模块：`v1.9.2` / `10095`
- 内置 APK：`0.4.2-m17` / versionCode 20
