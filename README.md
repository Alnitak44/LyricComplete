# LyricComplete

面向网易云音乐的社区歌词补全 LSPosed 模块。当官方歌词缺失、只有不滚动的纯文本、或歌词无效时，用社区维护的带时间轴歌词在**本机**补全歌词显示；官方已有普通滚动或逐字歌词时完全不查询、不修改。纯音乐（`pureMusic` 或纯音乐占位）会被完全跳过。

> 当前为开发版 0.2.5，包名 `dev.lyricpatch.probe` 为开发期包名，正式发布前会更换。

## 工作方式

- 以 LSPosed 模块形式注入网易云音乐主进程（仅 `com.netease.cloudmusic`）。
- 从 `MediaSession` 元数据获取音乐 ID，并只读检查 `files/LrcCache/<id>` 的本地歌词权重。
- 仅当官方结果确定为权重 0 时，才向社区源查询。
- 社区命中后：先备份原文件，再用社区稿生成网易云 `LrcCache` JSON 并原子写入，刷新歌词界面。
- 社区只存**基础带轴歌词**（`lines`，可选逐字 `words`）；LRC、YRC、网易 JSON、词幕 JSON 全部在客户端生成。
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
| `data/<shard>/<id>.json` | 社区歌词；`shard` 为 `musicId % 100` 的两位补零 |
| `requests/<id>.json` | 自动上报生成的待补请求 |
| `schema/lyric-v1.schema.json` | 社区歌词 JSON Schema |
| `scripts/validate.py` | 数据校验器（CI 与本地共用） |
| `worker/` | 可选 Cloudflare Worker：歌词镜像 + 上报接收 |
| `.github/` | CI 与 issue 模板 |

## 社区歌词格式

一首歌一个文件：`data/<id % 100>/<id>.json`。

```json
{
  "musicId": 3391772362,
  "version": 1,
  "source": "community",
  "lines": [
    {
      "start": 12340,
      "end": 16000,
      "text": "一行歌词",
      "words": [
        {"start": 12340, "end": 13000, "text": "一行 "},
        {"start": 13000, "end": 16000, "text": "歌词"}
      ]
    }
  ],
  "translation": [{"start": 12340, "text": "翻译"}],
  "romanization": [{"start": 12340, "text": "罗马音"}]
}
```

- 时间单位毫秒；`start`、`end` 必填且 `end >= start`（客户端对缺失的 `end` 有容错，但社区数据按 schema 要求填写）。
- 有 `words` 即逐字歌词（权重 2）；没有 `words` 就是普通滚动歌词（权重 1）。`words` 内的文本会按逐字渲染，行 `text` 建议与 `words` 拼接一致。
- `translation` / `romanization` 可选。
- 不允许 `pureMusic: true`；不允许空歌词。
- 完整规则见 `schema/lyric-v1.schema.json` 与 `scripts/validate.py`。

## 参与贡献

1. Fork 本仓库。
2. 新建 `data/<shard>/<id>.json`（例如音乐 ID `3391772362` → `data/62/3391772362.json`）。
3. 本地跑 `python scripts/validate.py data requests`。
4. 提交 PR；CI 会自动校验，维护者审核后合并。
5. 如果 `requests/<id>.json` 存在，可在同一 PR 中删除它。

自动上报只是「有人想要这首歌」的信号，不是歌词投稿。请勿把没有歌词文件的请求当作已补全。

## 客户端设置（0.2.5）

- 总开关「启用自动补全」（默认开，页面顶部独立卡片）
- 同时写入词幕文件（默认关）
- 诊断日志（默认关）：写 `files/LyricPatch/logs/lyricpatch.log`，不走 LSPosed 日志
- 运行提示（Toast，默认开）：补全或上报成功时弹出短提示
- 自动上报缺失歌词（默认关）：仅当官方权重 0 且社区查无结果时，上报数字音乐 ID 与客户端版本
- 社区源：固定为 GitHub 上本仓库的 `data/{shard}/{id}.json`，设置页只读显示、不再可改
- 上报地址：默认 `https://lyriccomplete.naayo.workers.dev/report`（已部署的 Worker），留空不上报；填写框仅勾选「自动上报缺失歌词」时展开显示

无论诊断日志是否开启，关键运行事件（`module loaded` / `community hit` / `community miss` / `lyric applied` / `cache persisted` / `report ok`）都会写入 `files/LyricPatch/logs/lyricpatch.log`。

写盘位置（网易云音乐应用外部目录 `Android/data/com.netease.cloudmusic/files/`）：

- `LrcCache/<id>` — 网易云内歌词（主）
- `LyriconDownload/<id>` — 词幕状态栏（可选）
- `LyricPatch/backup/...` — 覆盖前备份
- `LyricPatch/community/<id>.json` — 本地社区稿（优先于网络源）
- `LyricPatch/reported.txt` — 已上报音乐 ID 去重记录

## Worker（可选）

完全依赖 GitHub 也能读歌词（raw 地址）。Worker 解决三件事：为 raw 加速/代理，接收匿名「自动上报」，以及提供密码保护的管理后台。

- `GET /lyrics/<id>.json` → 代理 GitHub raw，Cache API 缓存
- `POST /report` → 用 GitHub Contents API 在 `requests/<id>.json` 创建请求文件（已存在则返回 duplicate）
- `GET /admin` → 管理员后台（`ADMIN_PASSWORD` 登录）：查看待补请求、粘贴 LRC / `lines` JSON 提交歌词；Worker 写入 `data/<shard>/<id>.json` 后自动删除对应 `requests/<id>.json`
- `GET /health`

部署见 `worker/README.md`。当前已部署实例：`https://lyriccomplete.naayo.workers.dev`，管理后台为 `https://lyriccomplete.naayo.workers.dev/admin`。需要 secret `GITHUB_TOKEN`（仅此仓库 Contents 读写）、`ADMIN_PASSWORD`（后台登录密码）和可选的 `SESSION_SECRET`，以及 vars `GITHUB_OWNER`、`GITHUB_REPO`、`DATA_BRANCH`。

## 构建

需要 JDK 21 与 Android SDK（android-36、build-tools 36.0.0）：

```powershell
.\app\build.ps1
```

脚本默认使用 `D:\项目\A-工具` 下的 JDK 与 SDK，可用 `JAVA_HOME` / `ANDROID_SDK_ROOT` 覆盖。产物在 `app/build/lyricpatch-0.2.5.apk`。签名 keystore 与构建产物不入库。

## 文档

- `docs/roadmap.md` — 路线图与待验证事项
- `docs/device-test-plan.md` — 0.2.1 真机验证记录（历史）

## License

MIT
