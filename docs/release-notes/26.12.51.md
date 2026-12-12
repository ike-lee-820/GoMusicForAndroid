# GoMusic 26.12.51

versionCode 255 / versionName `26.12.51`。**修「歌单同步机制出错」与「播放音乐很卡顿」**。

改动前建了回滚点：远端 tag `backup-26.12.50` 与分支 `backup/pre-26.12.51`，均指向 `a5d49d8`（26.12.50）。

## ② 歌单同步机制出错

### A. 可写性靠猜 → 权威分类

`Netease.userPlaylists(uid)` 用 `/user/playlist`（自建 + 收藏混合列表），靠 `creator.userId` 和 `subscribed` 推 `readOnly`。不同部署这两个字段经常整个缺失或异常：

- `creator.userId = 0` → `(creatorId != null && creatorId != uid)` 成立，**自建歌单被判只读**，本地改名/加删歌/排序一律不上传；
- 收藏歌单 `subscribed` 缺失、creator 也缺失 → **被判可写**，强同步去打 `/song/order/update` 得到 `401 无权限操作歌单`（26.12.30 日志里就有一条），删除同步也会走错 `/playlist/delete` 与 `/playlist/subscribe` 分支。

现在新增 `playlistIdsOf("create"/"collect")` 与 `playlistOwnership(uid)`，按文档走 **`/user/playlist/create`、`/user/playlist/collect`** 分页（`limit=100` + `offset`，`more=false` / 不足一页停止），60 秒内复用。`userPlaylists` 以这两路为准判 `readOnly`（`specialType=5` 的「我喜欢的音乐」仍只读）；**两路都没拿到时退回原推断**，不会因接口偶发失败把全部歌单判错。

### B. 超过 1000 首的歌单丢歌（Issue #452）

`playlistSongs` 依赖 `/playlist/detail` 的 `trackIds` 再按 100 个一批 `/song/detail` 补齐。文档与 Issue #452 说明：`tracks` 只给 10 首，`trackIds` 虽完整但对超大歌单同样会被截断。截断后不只是少同步几百首，随后的 `/song/order/update` 还会**只带半份 id 把云端其它歌挤掉**。

现在新增 `playlistAllTracks`：`/playlist/track/all?id=&limit=1000&offset=<歌曲偏移>` 分页（offset 是歌曲偏移，不是页码），在 `trackIds` 为空 / 少于 `trackCount` / 正好卡在 1000 边界时启用；按原 `trackIds` 顺序排好，再把分页里多出来的歌追加到末尾（顺序未知但**一首不丢**）。该接口返回体自带完整歌曲信息，常规补详情逻辑抽成 `finishPlaylistSongs` 复用，只对信息不全的歌打 `/song/detail`。1500 首歌单：旧 1000 首 / 11 个请求 → 新 **1500 首 / 3 个请求**。

### C. 写接口挤占播放主客户端

`/playlist/tracks`、`/playlist/create`、`/playlist/delete`、`/playlist/update`、`/playlist/order/update`、`/song/order/update`、`/playlist/subscribe`、`/playlist/rename` 等原先 `get(...)` 不带 `http`，默认走 `Http.client` —— 与搜索、播放解析共用 dispatcher；全量同步一跑，几十个写请求就排在播放解析前面。现在 **10 类写接口全部 `http = syncClient, tries = 1`**，封面上传也从 `Http.client.newCall` 改到 `syncClient`。`get()` 统一拼 `timestamp`，满足文档「v4.29.7 后登录后请求要带 timestamp」的要求。

## ① 播放很卡顿

除了上面的写接口隔离，还有三层同时爆发：强同步每次进 App / 回前台跑（`force=true`，每 4 张歌单一批）、播放器 `ParallelHttpDataSource` 默认 6 条连接分段、`PreCache` 整首预缓存再 3 条连接，外加 `syncClient` 原先 16 个同 host 并发。

新增 **`SyncGate`**（计数式，不是布尔 —— 排队的下一次强制同步会在本轮 try 里起新一轮，外层 finally 不能提前清标记）：

| | 空闲 | 同步中 |
|---|---|---|
| 播放器分段连接 | 6 | **3**（`effectiveThreads`，最低 2） |
| 整首预缓存 | 3 | 挂起等待最多 20s，再继续（任务不取消） |
| 同步批并发 | 4 张 | **2 张**（播放中） |
| `syncClient` 同 host 并发 | 16 | **6** |

`SyncGate.begin()` 在 `syncNmPlaylists` 启动，`finally { SyncGate.end() }` 无论成功/失败/排队重跑都复位。用户要求的「每次启动/强制刷新强同步」「播放时优先缓存整首+下一首」都**没跳过**，只是让路：同步结束音频并发立即恢复，预缓存按「当前首 → 下一首」继续。

## 等效验证

| 场景 | 结果 |
|---|---|
| 自建歌单 `creator.userId=0` | 旧判只读（错）→ 新判可写 ✅ |
| 自建歌单 creator/subscribed 全缺失 | 仍可写 ✅ |
| 收藏歌单 `subscribed` 缺失但 collect 命中 | 旧判可写（会吃 401）→ 新判只读 ✅ |
| 收藏歌单正常带 subscribed / 我喜欢的音乐 | 仍只读 ✅ |
| 两路分类接口都失败 | 退回旧推断，不误判 ✅ |
| 1500 首歌单 | 旧 1000 首、丢 500、11 请求 → **1500 首、丢 0、3 请求**；前 1000 首顺序与 trackIds 一致 ✅ |
| 常规 300 首歌单 | 不触发分页，请求数不变 ✅ |
| SyncGate 嵌套排队重跑 | 不提前复位，全部结束才恢复 6 / 3 条 ✅ |
| 静态 | 14 处 `http = syncClient, tries = 1`、封面上传走同步池、分类/分页/让路全链路齐全 ✅ |

## 说明

- 分页兜底拿到的「超出 trackIds 的那部分歌」只能追加到末尾，云端真实顺序未知；至少保证曲目不丢，也不会再发半份 `/song/order/update` 挤掉云端其它歌。
- 权威分类接口失败（403 / 超时 / 未登录）时退回 `/user/playlist` 的旧推断，此时可写性判断仍可能与云端不一致，**不会**因此中断同步或删本地歌单。
- 你附的 30 个链接（含 Issue #452、api-enhanced 封面页、QQ 音乐两个歌单页与 26 个接口地址）解析服务全部报「请求失败」，沙盒直连该域仍 403；以上按你贴出的接口正文实现，**未做实机联网/播放/同步验收**，以 CI 编译＋签名校验为准。建议实机验证：开「输出网络日志」看是否出现 `/user/playlist/create`、`/user/playlist/collect` 与 `/playlist/track/all`，以及同步期间播放是否还卡。
- 26.12.50 及更早改动全部保留。
