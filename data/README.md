# 社区歌词数据

本目录存放社区维护的歌词正文，**一首歌一个文件**：

```
data/<musicId % 100 的两位补零>/<musicId>.json
```

例如音乐 ID `3391772362` 的文件是 `data/62/3391772362.json`。

## 文件格式

```json
{
  "musicId": 3391772362,
  "version": 1,
  "source": "community",
  "lines": [
    {"start": 12340, "end": 16000, "text": "一行歌词"}
  ]
}
```

- `musicId` 必须与文件名一致。
- `lines` 不能为空，按 `start` 升序；时间单位毫秒，`end >= start`。
- 带 `words` 的行（逐字）为权重 2；没有 `words` 的为普通滚动，权重 1。
  `words` 的每项形如 `{"start": 12340, "end": 13000, "text": "一行 "}`，文本拼接应等于该行 `text`。
- 可选 `translation` / `romanization`：`[{"start": 12340, "text": "..."}]`。
- 不要写 `pureMusic: true`，不要把没有时间轴的纯文本当作歌词提交。
- 单文件不超过 2 MB，行数不超过 5000。

完整约束见 `schema/lyric-v1.schema.json` 与 `scripts/validate.py`。

## 贡献流程

1. Fork 仓库，新建或修改对应的 `<id>.json`。
2. 运行 `python scripts/validate.py data requests` 确认通过。
3. 提交 PR，CI 自动校验，维护者审核后合并。
4. 如果存在同 ID 的 `requests/<id>.json`，请在同一 PR 里删除它。

同一 ID 再次提交更高权重的歌词（例如把普通滚动升级为逐字）时，直接把 `version` 加一并替换文件内容。
