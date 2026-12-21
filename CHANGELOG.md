# 更新记录

## v1.7.3
- 新增启动免责声明弹窗：首次需等待 10 秒才能同意，之后每次打开都会弹出（无需等待）
- 支持勾选「不再弹出」；同意状态仅存本机
- 说明页新增免责声明卡片

## v1.6.1
- 目标缺失时自动生成 `repair.sh` / `repair.md`（带当前 Eta 的 APK 路径），Eta 一条命令即可自校准
- 手册补充“未处于注入状态也能完成校准”的说明

## v1.6.0
- 新增外部锚点覆盖：`/sdcard/io.github.etapurge/targets.json` 优先级最高
- 新增 `tools/reanchor.py`：自动定位 5 个目标方法并写出 targets.json
- Eta 升级后不再需要重编模块

## v1.5.5
- 每个目标支持多组备选锚点（prompt / retry / compaction / permission / subagent）
- 无桌面图标版构建（`NOLAUNCHER=1`）

## v1.5.4
- Eta 升级自动提示（版本变化持久化）
- 一键导出诊断 `diagnostics-<时间>.zip`

## v1.5.3
- 运行时文件迁到 `/sdcard/io.github.etapurge/`（config / hook-status / hook）
- 旧目录文件自动迁移

## v1.5.2
- 修复「向 Eta 请求状态」误报未响应：三通道合并 + 新鲜度判断
- 新增存储权限与「去授权」入口

## v1.5.1
- 上游规则变化改为按内容指纹/blob sha 判断（修正“规则已变更”误报）

## v1.5.0
- 新增上游 dsh-purge 规则更新检测（版本 + 规则文件）
- 状态页新增「检测更新」按钮

## v1.4.1
- 补丁状态可解释：命中 / 已覆盖 / 本段未出现 / 关闭

## v1.4.0
- 56 项注入/清洗补丁表（`assets/patches.json`），WebUI 新增「清洗 56」页
- 修复 Android 15 edge-to-edge 标题重叠、包可见性导致的“未安装”

## v1.0.0 ~ v1.3.0
- 首个可用版本：提示词注入、拒绝/继续重试、压缩兜底、权限放宽、子代理信封
- 修复上下文获取（system context 误用）、角色会话默认注入、共享配置文件通道
