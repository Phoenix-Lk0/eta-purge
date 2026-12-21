# Changelog

## 1.8.0（最终版）

> 集中修复此前积累的各类问题，作为功能定型版本；后续不再频繁迭代，仅在必要时不定期更新。
> 反馈：[酷安](https://www.coolapk.com/u/20048075) · [GitHub](https://github.com/dfkcj)

### 安装失败修复（-124）

- 修复全新安装报 `-124`：`resources.arsc` 强制未压缩存储并 4 字节对齐，`check-apk.py` 加断言防止回归。

### 卡死与黑屏修复

- 修复滑动后点顶部分组卡死：状态查询阻塞 JS 线程最长 3.6 秒，已压到 450ms 内。
- 修复打开软件全黑无反应：状态调用无异常保护导致渲染中断，现在出错也会渲染界面并提示。
- 轮询改为让路机制，用户操作时不抢 JS 线程；分组切换不再触发桥调用。

### 开关与注入

- 修复总开关关掉后子功能仍生效：三处钩子漏检总开关，已统一加门禁。
- 修复拒绝重试静默失效：`cause` 为 null 时抛 NPE 吞掉真实异常。
- 修复规则读不到 Eta 侧最新数据：候选目录漏了 `io.github.mangi.eta/files`。

### 性能与资源

- 规则探测加 500ms 缓存、状态落盘加 2 秒节流，消除高频 IO。
- 修复安装会话失败后泄漏、`PurgeApp` 流未关闭，以及状态接口单点失败导致整页空白。

### 更新说明

- 恢复为交接包行为：纯文本渲染、1200 字截断，不再做 Markdown 转换。

## 1.7.8

### 安装失败修复

- 修复部分设备全新安装报 `-124`：`resources.arsc` 必须未压缩存储并 4 字节对齐。
- 打包脚本改为强制 STORED，`check-apk.py` 增加对应断言。

### LSPosed 作用域

- 新增 `scope.list`（`io.github.mangi.eta`）：LSPosed 显示为推荐作用域，不锁定。
- 补全 `module.prop` 的 `name`/`description`/`author`/`version`/`versionCode`。

### 更新页

- 显示当前已安装版本的更新内容，不必等有新版本。
- 本版与新版说明分开缓存，互不覆盖。

### 其他

- 状态页版本号改为实测读取，不再显示上一版本残留值。
- 状态文件写入失败不再静默，失败原因可见。
- 1.7.7 Release 保留，不做改动。

## 1.7.7

- 修复状态页版本号显示为旧版本（例如已装 1.7.6 却显示 1.4.0）的问题：
  `hook-status.json` 的 `moduleVersionName` / `moduleVersionCode` 现在优先从
  `PackageManager` 实测读取，读不到才回退编译期常量。
- 新增 `moduleVersionSource` 字段（`verified` / `fallback`），状态页会标出
  “版本号来自编译期常量，非实测”，避免把版本号误当成真实运行版本。
- 修复状态文件写入失败被静默吞掉的问题：`writeStatusFile()` 不再
  `catch (Throwable ignored)`，失败原因写入 `statusWriteError` 字段与 `hook.log`，
  状态页直接可见。
- 状态文件改为“先写 `.tmp` 再 rename”，进程被杀不会留下半个 JSON。
- 新增启动后延迟落盘兜底（`scheduleStatusWrite`）：`adoptContext` 早期写失败时，
  1.5 秒后自动重试一次，不再出现整轮运行都没有状态文件的情况。
- 修复 `:voice` / `:recognition` 等辅助进程抢先写状态文件的问题：状态与日志
  现在只由目标主进程写入，避免辅助进程用空 `targets` 覆盖主进程的权威状态。
- 修复状态文件落盘目录：注入进程运行在 Eta 的 uid 下，受 Android scoped storage
  限制无法写入 `io.github.etapurge` 的外部目录；候选目录改为优先使用目标应用
  自己的 `getExternalFilesDir()`，模块 UI 侧按同一路径读取。
- `Bridge.statusFiles()` 同步补上目标应用外部目录候选，状态页能读到最新状态。
- 修复 `scripts/check-apk.py` 对无静态作用域版本的误报：不再要求
  `META-INF/xposed/scope.list`，改为断言 `staticScope=false` 且 `scope.list`
  不得存在。
- 修复 `tools/reanchor.py` 的默认输出路径，改为
  `/sdcard/Android/data/io.github.etapurge/files/targets.json`。
- 1.7.6 Release 保留，不做改动。

## 1.7.6

- 本机备份加入当前规则快照、规则哈希和基线信息。
- 回滚时同时恢复配置和规则，规则写入共享配置文件后由 Eta 进程重新加载。
- 新增“自动备份当前规则”，默认开启，按规则哈希去重。
- 检查更新并安装前自动备份当前规则。
- 自动备份与手动备份统一使用“备份 年-月-日 时:分”名称。
- 备份列表在“回滚”旁新增“删除”，只删除本地备份文件。
- 修复 WebView 未处理确认弹窗导致删除按钮无效果的问题。
- 1.7.5 Release 保留，不做改动。
