# LyricPatch 真机验证计划（0.2.1，历史）

> 本文记录 0.2.1 的验证计划；0.2.2 新增的自动上报与默认 GitHub 源尚未做真机验证。

设备：realme RMX5010（Android 16 / SDK 36），LSPosed 2.2.0，网易云音乐 9.5.81（9005081）。

APK：`D:\项目\X-网易云音乐歌词补全\app\build\lyricpatch-0.2.1.apk`

- 大小 37411 字节
- SHA-256 `8002EC20EFB06237FD7B0C18FE09C273A56A72455A560FDB929F29D5C26DFC16`
- 包名 `dev.lyricpatch.probe`（与 0.1.0 探针同包同签名，可直接覆盖安装，LSPosed 作用域保留）

## 0. 连接设备后先做的只读检查

1. `adb devices -l` 确认设备在线。
2. `adb install -r app\build\lyricpatch-0.2.1.apk`（只替换模块本体，不触碰网易云数据）。
3. `adb shell am start -n dev.lyricpatch.probe/.SettingsActivity` 打开设置页，确认界面正常。
4. 查看 `files/LyricPatch/logs/lyricpatch.log`，确认有 `module loaded version=0.2.1`。
5. 确认 `files/LrcCache/3391772362` 的当前字节数（应为 1183，weight 0）。

## 1. 写盘测试（需先向用户申请）

会写入/改动的文件：

- 新增 `/storage/emulated/0/Android/data/com.netease.cloudmusic/files/LyricPatch/community/3391772362.json`
  （测试用社区稿，来自 `fixtures\community\3391772362.json`，权重 1，50 行，由 3391772362 的官方纯文本等距排轴得到）。
- 覆盖 `/storage/emulated/0/Android/data/com.netease.cloudmusic/files/LrcCache/3391772362`
  （原文件 1183 字节、无时间轴，权重 0；模块会先备份到
  `files/LyricPatch/backup/LrcCache/3391772362.orig`）。

步骤：

1. `adb push fixtures\community\3391772362.json /sdcard/Android/data/com.netease.cloudmusic/files/LyricPatch/community/3391772362.json`
2. 打开设置页，把「诊断日志」打开并保存（`debug_log=true`），然后强停网易云再启动。
3. 播放 3391772362：`adb shell am start -W -a android.intent.action.VIEW -d "orpheus://song/3391772362"`。
4. 期望 LSPosed 日志（前缀 `LyricPatch`）依次出现：
   - `metadata id=3391772362 localWeight=0`
   - `community local hit id=3391772362 weight=1 lines=50`
   - `patched k0 id=3391772362 officialWeight=0 communityWeight=1`
   - `cache persisted id=3391772362 weight=1`
5. 打开网易云歌词页：应显示滚动歌词（不再是纯文本）。
6. `adb pull` 回 `LrcCache/3391772362`，确认 `lrcVersion>0` 且 `lrc` 中有 `[mm:ss.xxx]` 时间轴，`yrc` 为空（权重 1）。
7. 重启网易云再放同一首：`localWeight=1`，不再出现社区命中日志（不再查询社区）。

## 2. 不应被改动的负样本

- 2709448648（官方普通滚动，权重 1）：`metadata ... localWeight=1`，无 community 请求、文件不变。
- 435278010（官方逐字，权重 2）：`localWeight=2`，无 community 请求、文件不变。
- 3461537882（纯音乐占位，权重 0）：会查社区；没有社区稿时必须保持原样。
- 未缓存过的歌（`localWeight=-1`）：不在 metadata 阶段预取，等官方结果确定为 0 才查。

## 3. 可选：`write_lyricon` 开关

打开设置页的「同时写入词幕文件」后，同一流程会额外写
`files/LyriconDownload/3391772362`（原文件若存在先备份 `.orig`），供词幕状态栏歌词读取。
用 `LyricsCodec.toLyriconDownloadJson` 的字段：`lrc / lrcTranslateLyric / yrc / yrcTranslateLyric / pureMusic / musicId / roma`。

## 4. 回滚

1. 强停网易云（`adb shell am force-stop com.netease.cloudmusic`）。
2. 把 `files/LyricPatch/backup/LrcCache/3391772362.orig` 复制回 `files/LrcCache/3391772362`。
3. 删除 `files/LyricPatch/community/3391772362.json`。

若 `.orig` 不存在，说明覆盖前原文件本来就不存在，直接删除生成的 `LrcCache/<id>` 即可。

## 5. 逐字（权重 2）用例

把 `fixtures\community-verbatim\3391772362.json` 以同一路径推送（覆盖上面的权重 1 稿）后重复第 1 节：
期望 `community local hit ... weight=2`、`patched ... communityWeight=2`，生成 `yrc` 非空。

