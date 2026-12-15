# 更新日志

## 0.2.17 — 2026-12-16

首个公开发布版本。

### 主要功能

- 网易云音乐缺少歌词、只有静态歌词或歌词不滚动时，从社区补全带时间轴歌词。
- 官方已有普通滚动或逐字歌词时保持原样；纯音乐完全跳过。
- 可选自动上报缺失歌曲、同时写入词幕歌词、诊断日志和运行提示。
- Worker 提供歌词读取、匿名上报接收和密码保护的管理后台。

### 本版改动

- 社区服务统一到 `https://lyriccomplete.ruzmarin.xyz`，客户端只需填写一个服务域名。
- 歌词与上报固定使用 `/lyrics/<音乐ID>.lrc` 和 `/report`，移除 jsDelivr 与 GitHub raw 回退。
- 旧 `indevs.in`、`workers.dev` 配置会自动迁移；无法安全映射到固定路径的旧上报配置会关闭自动上报。
- Worker 仅绑定新自定义域，关闭 `workers.dev` 和预览地址。
- README 改为以安装、使用和排查为主。

### 安装

1. 下载 `lyricpatch-0.2.17.apk` 并覆盖安装。
2. 在 LSPosed 中确认 LyricComplete 已启用，并勾选网易云音乐作用域。
3. 强制停止网易云音乐后重新打开。

### 文件校验

- 大小：62,563 字节
- SHA-256：`EB46FB57C7B0BD5ED2DE6A9A0D01383BD09EF16270AAAE353C685EC4D88C4575`

更早的开发记录见 [docs/roadmap.md](docs/roadmap.md)。
