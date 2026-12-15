# 路线图与待确认事项

更新：2026-12-16 · 客户端 0.2.13

## 已定的核心约束

- 只补官方缺漏：官方逐字（2）不动、官方普通滚动（1）不动；只有官方确定为 0（无歌词 / 不滚动 / 纯文本）才查社区。纯音乐（-2）完全跳过：不查社区、不上报。
- 本地权重只作为「官方缓存结果」的快速判据；本地文件不存在、加载中、错误（-1）不当作 0。
- 社区只存普通 LRC 文本（行级时间轴，权重 1），不再存 JSON / `words`；YRC / 网易 JSON / 词幕 JSON 都由本地生成。
- 默认不写 `LyriconDownload/`；设置里单独开关「同时写入词幕文件」。
- 社区数据完全放 GitHub：`data/<id % 100 两位>/<id>.lrc`；`requests/<id>.json` 存待补请求。

## 已完成

- Worker 安全加固（2026-12-16，无客户端改动）：管理后台强制 HTTPS（HTTP 页面 308 跳转、写请求拒绝）并启用 HSTS/CSP 收紧；登录失败状态持久化到 Durable Object，连续 5 次后指数退避（30 秒起、最长 15 分钟），单 IP 每天最多 40 次失败、全站每天 500 次；IPv6 按 `/64` 聚合；登录失败校验 fail-closed；Cookie 升级为 `__Host-` 前缀并把签名密钥绑定 `SESSION_SECRET + ADMIN_PASSWORD`，轮换任一密钥立即失效；写接口要求同源 + JSON、增加真实请求体字节上限和每分钟 20 次管理写预算。
- 0.2.13：修复 0.2.12 无轴歌词提示不显示（原文已保留）。在 `v0` 生成 `LyricInfo` 后检查 `getSortLines()` 是否含提示文本；缺失时把提示作为一条普通无时间轴 `CommonLyricLine(notice, 0, Integer.MAX_VALUE)` 插入（系统「该歌词不支持自动滚动」行之后），原文行不动；提示/刷新日志改为 info 级。
- 0.2.12：修复上报提示把无轴歌词“顶掉”的问题。原实现给无轴（不滚动）歌词前加了 `[00:00.00]` 时间轴提示，网易云 `y.G` 只要看到任何带时间轴的行就把整首判为滚动歌词（isUnscroll=false），不带时间轴的原歌词全部被丢弃。现在无轴歌词的提示改为普通无时间轴文本行（`LyricsCodec.prependPlainNotice`），原文保留。提示只存在于内存显示副本（`buildNoticeCopy`），不落盘。
- 0.2.11：移除歌词备份。改写 `LrcCache` / `LyriconDownload` 前不再复制 `.orig` 到 `LyricPatch/backup/`；要恢复原歌词，删掉被改写的歌词文件，网易云会重新获取。
- Worker 防滥用（2026-12-15，无客户端改动）：`/report` 每 IP 每分钟 6 次、每 IP 每天 20 次、全站每天 200 次预算（Durable Object `RateGuard`，日计数落 DO 存储）；上报前用网易云歌曲接口校验 ID 真实存在（缓存 24h），假 ID 404；已有请求 / 已有歌词返回 duplicate / already，不重复写；请求体 >1KB 返回 413；`/report` 不再放开 CORS；`/admin/api/login` 每 IP 每分钟 10 次；`/lyrics` 缓存未命中回源时也计数（每 IP 每分钟 60 次、全站每天 30000 次）。阈值在 `worker/wrangler.toml` 的 `[vars]`。
- 0.2.10：前端重做。模块设置页改为卡片式布局（应用图标头部、总开关状态卡、编号步骤、图标开关行、工作方式说明、可折叠的高级区、自绘开关控件）；管理后台重做（歌曲封面/歌名/歌手、搜索与筛选、LRC 实时预览与格式提示、自定义确认框、更多菜单）。后台列表通过网易云歌曲接口补全歌曲信息（服务端缓存 24 小时，仅用于展示，接口不可用时自动退回只显示 ID）。安卓设置页仅做了等比设计稿截图和编译验证，未在真机/模拟器上运行（当前机器无法启动模拟器）。
- 0.2.9：修复上报成功后的歌词提示不显示——LrcLoaderManager 首次 `onLrcLoaded` 后已移除 listener 列表，晚到的 `o0()` 被静默忽略；现在在 `v0()` 时捕获 `f74319e` 的 listener 列表，晚到通知前重新挂回再调用 `o0()`。管理后台新增删除：请求卡片可「删除请求」/「删除歌词」，手动 ID 可删除歌词（`POST /admin/api/delete`，target=`request`/`data`）。
- 0.2.8：修复 0.2.7 真机实测全链路不可用。日志确认 `raw.githubusercontent.com` 被 `Connection reset`、`*.workers.dev` 被 DNS 污染到 Facebook IP；Worker 绑定自定义域 `lyriccomplete.nayo.indevs.in`，客户端社区源改为 Worker 自定义域 → jsDelivr → GitHub raw 回退，上报地址默认同域并自动迁移旧值；HTTP 超时放宽到 4s。另补入第一首社区歌词 `data/62/3391772362.lrc`。
- 0.2.7：歌词内提示代替 Toast：补全成功第一行插入 `[00:00.00]Fixed by LyricComplete`；上报成功的无轴歌词第一行插入 `[00:00.00]已上报无轴音乐，等待社区补充`；原 00:00 行顺延 1ms。
- 0.2.6：社区仓库改为只存普通 `.lrc` 文本（`data/<shard>/<id>.lrc`），删除 JSON Schema；客户端、Worker、管理后台、校验器同步改为解析/校验/写入 LRC。
- 0.2.0：真机主链路验证通过。3391772362（官方权重 0）→ 本地社区稿 → `LrcCache` 写盘 → 网易云歌词页滚动并高亮。
- 0.2.1：诊断日志改写到 `files/LyricPatch/logs/lyricpatch.log`；设置页尝试修复 prefs 权限（待真机复验）。
- 0.2.5：纯音乐独立为 -2 跳过；Worker 新增密码登录的管理后台（查看 requests、粘贴 LRC 提交歌词，写入 data 后自动删除对应 requests 文件）。
- 0.2.4：补全 / 上报成功时弹出 Toast（可在设置关闭），关键运行事件始终写入日志文件。
- 0.2.3：设置页前端调整：总开关独立置顶；社区源固定为 GitHub（移除可编辑输入框）；上报地址仅在开启自动上报时展开（高度 + 淡入动画）。
- 0.2.2：默认社区源指向本仓库 `data/{shard}/{id}.lrc`；`{shard}` 占位符；可选「自动上报」：官方权重 0 且社区查无结果时上报数字音乐 ID（`ReportClient` → Worker `/report` → `requests/<id>.json`）；设置页新增开关与上报地址；仓库、CI 校验器、Worker 已建立。

## 下一步

### 0.2.x 收尾（需要手机接回）

- 0.2.2 真机验证：设置页新增项、prefs 权限修复、默认 GitHub 源、自动上报（需先部署 Worker 才能收到）。
- 验证网络 404 被判为确定性未命中才会触发上报；超时 / 5xx 不上报。
- 观察写入后网易云后续请求是否覆盖缓存、重启后是否仍生效。
- 验证 `write_lyricon` 打开后 `LyriconDownload/<id>` 生成并被词幕读取。

### 0.3 稳定性

- 版本适配：hook 点（`module.lyric.e#k0/S/v0`、`LyricData` 字段）启动时探测，缺字段就禁用对应功能而不是崩。
- 处理异步晚到：`refreshIfCurrent` 的 `o0` 在 listener 已清空时是 no-op，需确认是否要强制重新走一次加载。
- 明确逐字（yrc）在 `v0` 的启用条件（`e$d.f74334h`）；社区稿只提供权重 1 的普通滚动。
- 设置项：手动刷新、单曲停用、日志导出。
- 客户端解析 GitHub raw 失败时的重试策略（当前失败 TTL 30 秒）。

### 0.4 社区运营

- 投稿：PR + CI 校验 + 维护者审核；Issue 模板收集没有能力提交 PR 的请求。
- 审核：抽检时间轴、对比官方原文、处理恶意稿件；保留 git 历史即可回滚。
- 角色：先维护者一人 + 邀请制贡献者。
- 可考虑：给 `requests/` 打标签的 bot、按月份归档已关闭请求。

### 0.5 数据量与可用性

- GitHub 仓库单文件 2 MB 上限足够（单首歌词通常 5–100 KB），全仓库建议控制在 1 GB 内。
- 已部署 Worker 并绑定自定义域 `lyriccomplete.nayo.indevs.in` 作为默认源；`raw.githubusercontent.com` 仅作末级回退。
- 上报量过大：Worker 内置防滥用已上线（见「已完成」）；仍不够时可在 Cloudflare 控制台加 WAF Rate Limiting 或启用 `REPORT_TOKEN`。
- 可选索引文件 / manifest 以减少 404（目前不必要）。

### 1.0 发布

- **正式发行前必须更换临时 Worker 自定义域 `lyriccomplete.nayo.indevs.in`**（借用 `nayo.indevs.in` 子域，用户反馈剩余日期不多）：换用正式域名，并同步改 `SettingsKeys.WORKER_HOST`、`worker/wrangler.toml` 的 routes 与 README。
- 正式包名（不再用 `dev.lyricpatch.probe`），固定 release keystore 与签名校验。
- 版本更新检查（只提示，不自动安装）。
- 文档站：安装、作用域、设置、常见问题、数据规范。

## 尚不明确 / 待验证

1. 写 `LrcCache` 后，网易云下一次 `S` 回来的是 `Version_Not_Update` 还是会覆盖（当前 S 的 after hook 会再次替换成社区稿）。
2. 网易云升级后 `e` 类与 `LyricData` 字段是否还在（需版本适配表）。
3. 词幕（Lyricon）读 `LyriconDownload` 的时机，以及写该目录是否会影响它自身的缓存。
4. 社区稿的 `lrcVersion/yrcVersion` 取值是否影响网易云的「歌词版本」判断（当前用 1）。
5. 多设备 / 多进程（`:nim_coexist_core` 已忽略）是否有其它歌词入口。
6. 0.2.2 设置页的 prefs 权限修复是否真的生效（0.2.0 实测需手动 chmod 644）。
7. 默认 Worker 自定义域 `lyriccomplete.nayo.indevs.in` 在手机网络已确认可达（0.2.8 真机验证通过）。
8. 0.2.9 待真机复验：上报成功后的歌词内提示注入、管理后台删除功能。
9. 0.2.10 待真机复验：新版设置页（自绘开关、折叠动画、图标资源、整体版式）在真机上的显示与交互；当前只做了编译验证和设计稿截图。
