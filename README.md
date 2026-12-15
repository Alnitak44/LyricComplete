# LyricComplete

面向网易云音乐的社区歌词补全 LSPosed 模块。当官方歌词缺失、只有不滚动的纯文本、或歌词无效时，用社区维护的带时间轴歌词在**本机**补全歌词显示；官方已有普通滚动或逐字歌词时完全不查询、不修改。纯音乐（`pureMusic` 或纯音乐占位）会被完全跳过。

> 当前为开发版 0.2.13，包名 `dev.lyricpatch.probe` 为开发期包名，正式发布前会更换。
>
> 注意：当前 Worker 自定义域 `lyriccomplete.nayo.indevs.in` 是临时借用 `nayo.indevs.in` 的子域，正式发行前必须更换。

## 工作方式

- 以 LSPosed 模块形式注入网易云音乐主进程（仅 `com.netease.cloudmusic`）。
- 从 `MediaSession` 元数据获取音乐 ID，并只读检查 `files/LrcCache/<id>` 的本地歌词权重。
- 仅当官方结果确定为权重 0 时，才向社区源查询。
- 社区命中后：用社区稿生成网易云 `LrcCache` JSON 并原子写入，刷新歌词界面。不再备份原文件；要恢复时删掉被改写的歌词文件，网易云会自己重新获取官方歌词。
- 补全成功时，歌词第一行会插入 `[00:00.00]Fixed by LyricComplete`（若原歌词已有 00:00 的歌词行，其时间会顺延到 00:00.001）。被上报等待社区补充的无轴歌词则在原文开头加一行不带时间轴的 `已上报无轴音乐，等待社区补充`，原歌词文字全部保留。
- 社区只存**普通 LRC 文本**（行级时间轴）；网易云 JSON、逐字 YRC、词幕 JSON 等全部由客户端本地解析生成。
- 可选把同一份歌词写到 `LyriconDownload/<id>`，供词幕（Lyricon）等状态栏歌词读取（默认关闭）。

| 官方歌词状态 | 权重 | 是否查社区 |
|---|---:|---|
| 有效逐字（`yrcVersion > 0` 且有词时间轴） | 2 | 否 |
| 有效普通滚动（`lrcVersion > 0` 且有行时间轴） | 1 | 否 |
| 无歌词 / 不滚动 / 纯文本 / 无效 | 0 | 是 |
| 纯音乐（`pureMusic: true` 或只有「纯音乐」占位） | -2 | 否，完全跳过（不查询、不上报） |
| 文件不存在 / 加载中 / 错误 | -1 | 否，等官方结果确定后再判断 |

## 目录

| 路径 | 内容 |
|---|---|
| `app/` | LSPosed 模块源码、资源、`build.ps1` |
| `app/signing/` | 开发签名 keystore（本地，不入库） |
| `dist/` | 打包产物 APK；旧版本在 `dist/archive/`（不入库） |
| `build/` | 编译中间产物（不入库） |
| `materials/` | 本地素材：`samples/` 歌词样本、`research/` 反编译与调研（不入库） |
| `archive/` | 旧版 0.1.0 探针工程（不入库） |
| `secrets/` | 本地凭据（不入库） |
| `data/<shard>/<id>.lrc` | 社区歌词（普通 LRC 文本）；`shard` 为 `musicId % 100` 的两位补零 |
| `requests/<id>.json` | 自动上报生成的待补请求 |
| `scripts/validate.py` | 数据校验器（CI 与本地共用） |
| `worker/` | 可选 Cloudflare Worker：歌词镜像 + 上报接收 + 管理后台 |
| `.github/` | CI 与 issue 模板 |

## 社区歌词格式

一首歌一个文件：`data/<id % 100>/<id>.lrc`，内容就是普通 LRC 文本：

```lrc
[00:12.340]第一句歌词
[00:16.800]第二句歌词
```

- 每行以 `[mm:ss.xx]` 或 `[mm:ss.xxx]` 开头；支持一行多个时间标签。
- 只存行级时间轴的普通滚动歌词（权重 1）；逐字、翻译、罗马音等不存，由本地生成。
- 可以保留 `[ti:...]`、`[ar:...]` 等标准元数据行（客户端忽略）。
- 不允许纯音乐占位；单文件不超过 2 MB，时间轴行数不超过 5000。
- 完整规则见 `scripts/validate.py`。

## 参与贡献

1. Fork 本仓库。
2. 新建 `data/<shard>/<id>.lrc`（例如音乐 ID `3391772362` → `data/62/3391772362.lrc`）。
3. 本地跑 `python scripts/validate.py data requests`。
4. 提交 PR；CI 会自动校验，维护者审核后合并。
5. 如果 `requests/<id>.json` 存在，可在同一 PR 中删除它。

自动上报只是「有人想要这首歌」的信号，不是歌词投稿。请勿把没有歌词文件的请求当作已补全。

## 客户端设置（0.2.13）

- 总开关「自动补全」（默认开，页面顶部独立卡片，实时显示启用状态）
- 同时写入词幕文件（默认关）
- 诊断日志（默认关）：写 `files/LyricPatch/logs/lyricpatch.log`，不走 LSPosed 日志
- 运行提示（默认开）：补全或上报成功时弹出短提示
- 自动上报缺失歌词（默认关）：仅当官方权重 0 且社区查无结果时，上报数字音乐 ID 与客户端版本
- 社区源：固定为 GitHub 上的本仓库数据，主路径是 Worker 自定义域 `https://lyriccomplete.nayo.indevs.in/lyrics/{id}.lrc`（依次回退 jsDelivr、GitHub raw）；收在「高级 › 数据来源与目录」里，只读不可改
- 上报地址：默认 `https://lyriccomplete.nayo.indevs.in/report`（已部署的 Worker 自定义域），留空不上报；填写框仅勾选「自动上报缺失歌词」时展开显示（旧 workers.dev 值会自动迁移）
- 「工作方式」卡片列出四类官方歌词状态的处理结果；有改动未保存时保存按钮上方会提示

无论诊断日志是否开启，关键运行事件（`module loaded` / `community hit` / `community miss` / `lyric applied` / `cache persisted` / `report ok`）都会写入 `files/LyricPatch/logs/lyricpatch.log`。

写盘位置（网易云音乐应用外部目录 `Android/data/com.netease.cloudmusic/files/`）：

- `LrcCache/<id>` — 网易云内歌词（主）
- `LyriconDownload/<id>` — 词幕状态栏（可选）
- `LyricPatch/community/<id>.lrc` — 本地社区稿（优先于网络源）
- `LyricPatch/reported.txt` — 已上报音乐 ID 去重记录

0.2.11 起不再生成 `LyricPatch/backup/`；旧版本留下的这个目录可以直接删掉。

## Worker（可选）

完全依赖 GitHub 也能读歌词（raw 地址）。Worker 解决三件事：为 raw 加速/代理，接收匿名「自动上报」，以及提供密码保护的管理后台。
客户端 0.2.8 起默认走 Worker 的自定义域 `https://lyriccomplete.nayo.indevs.in`（`*.workers.dev` 在部分移动网络会被 DNS 污染）。

- `GET /lyrics/<id>.lrc` → 代理 GitHub raw 的 `data/<shard>/<id>.lrc`，Cache API 缓存
- `POST /report` → 用 GitHub Contents API 在 `requests/<id>.json` 创建请求文件（已存在则返回 duplicate）
- `GET /admin` → 管理员后台（`ADMIN_PASSWORD` 登录）：待补请求列表带歌名、歌手、封面和搜索筛选；编辑器带 LRC 实时预览；Worker 写入 `data/<shard>/<id>.lrc` 后自动删除对应 `requests/<id>.json`；支持删除请求和删除已有歌词
- `GET /health`

`/report` 有内置防滥用（Durable Object 计数）：每 IP 每分钟 6 次、每 IP 每天 20 次、全站每天 200 次上报预算；上报前会校验 ID 是否真实歌曲，假 ID 直接 404，已存在请求或已有歌词不重复写；`/lyrics` 回源也限速（每 IP 每分钟 60 次、全站每天 30000 次，缓存命中不计数）。管理后台只接受 HTTPS；登录失败按 IP 持久计数，连续 5 次后指数退避，单 IP 每天最多 40 次、全站每天最多 500 次错误；管理写操作每 IP 每分钟最多 20 次。阈值在 `worker/wrangler.toml` 的 `[vars]` 里，细节见 `worker/README.md`。

部署见 `worker/README.md`。当前已部署实例：`https://lyriccomplete.nayo.indevs.in`（别名 `https://lyriccomplete.naayo.workers.dev`），管理后台为 `https://lyriccomplete.nayo.indevs.in/admin`。需要 secret `GITHUB_TOKEN`（仅此仓库 Contents 读写）、`ADMIN_PASSWORD`（后台登录密码）和独立的 `SESSION_SECRET`（必填；轮换任一密钥会立即使旧登录会话失效），以及 vars `GITHUB_OWNER`、`GITHUB_REPO`、`DATA_BRANCH`。

## 构建

需要 JDK 21 与 Android SDK（android-36、build-tools 36.0.0）：

```powershell
.\app\build.ps1
```

脚本默认使用 `D:\项目\A-工具` 下的 JDK 与 SDK，可用 `JAVA_HOME` / `ANDROID_SDK_ROOT` 覆盖。中间产物在 `build/`，APK 产物在 `dist/lyricpatch-0.2.13.apk`。签名 keystore（`app/signing/probe-debug.keystore`）与构建产物不入库。

## 文档

- `docs/roadmap.md` — 路线图与待验证事项
- `docs/device-test-plan.md` — 0.2.1 真机验证记录（历史）

## License

MIT
