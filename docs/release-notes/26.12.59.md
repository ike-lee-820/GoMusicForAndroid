# GoMusic 26.12.59

versionCode 263 / versionName `26.12.59`。**每一次切歌 / 播放歌曲请求一次提交歌曲播放状态**。

改动前建了回滚点：远端 tag `backup-26.12.58` 与分支 `backup/pre-26.12.59`，均指向 `efb8213`（26.12.58）。
本版只改 `Netease.kt`、`MainViewModel.kt`（+94 行）。

## 接口

```
GET /relay/play/state/submit?id=<歌曲 id>&progress=<当前音乐的总秒数>
```

| 参数 | 取值 |
|---|---|
| `id` | 网易云歌曲 id（`neteaseIdOf(ssid)`） |
| `progress` | 当前音乐的总秒数，`MediaController.duration / 1000` |
| `sessionId` | **不传**，后端自动生成，支持会话追踪与播放模式记录 |

- 走动态 `NM_BASE`，与项目全部 API 同源；测速完成前固定线路② `mapi.myocd.de5.net`，测速完成后自动跟随线路选择结果。
- `get()` 自动带 `timestamp` / `unblock` / `randomCNIP` / `cookie`，与既有接口一致。
- 新增独立 `playStateClient`（connect 3s / read 5s / call 8s）：与播放链路 `Http.client`、歌单同步 `syncClient` 物理隔开，上报再慢也不抢起播连接，也不会被全量同步挤掉。
- 单次、不重试、fire-and-forget，失败只写日志；凭证作 `cookieOverride` 只作用于本次请求，**不改全局 `Netease.cookie`**（26.12.30 的全局 cookie 踩踏就是这么来的）。

## 触发点（每次切歌 / 播放恰好一次）

| 事件 | 调用 |
|---|---|
| 主动点播 `playSongs` 提交队列后 | `reportPlayState(list[index].ssid)` |
| `onMediaItemTransition`（自动下一首 / 上一首 / 点队列 / 拖动切歌） | `reportPlayState(mediaItem?.mediaId)` |
| `attach` 重连且当前正在播放 | 补一次 |

`playSongs` 的 `setMediaItems` 紧接着会触发 `onMediaItemTransition`，用 **600ms 幂等窗口**合并成一次；600ms 后重新点同一首仍会再发，不会漏掉真实播放。

`progress` 的取法：MediaController 的 getter 只能在主线程读，所以先在主线程最多等 600ms（6 × 120ms）拿 `duration`，再切 IO 发请求 —— 全程仍只发一次，不阻塞起播；时长未就绪时 `progress=0`。

本地 / 插入曲库歌没有网易云歌曲 id，跳过并记一行日志。

## 等效验证

| 组 | 结果 |
|---|---|
| 接口与参数 | `/relay/play/state/submit`、`id`、`progress`、未传 sessionId ✅ |
| 线路 | 动态 `NM_BASE`，测速前即线路② ✅ |
| 一次语义 | 点播+transition 合并 1 次、每次切歌 1 次、600ms 后重点同一首再发 1 次 ✅ |
| progress | 245000ms → 245s，未就绪 → 0s ✅ |
| 隔离 | 独立客户端、cookieOverride、异常兜底 ✅ |
| 既有链路 | `onItem` / `prefetchAhead` / `pushHistory` 全部未改 ✅ |

## 说明

- 「当前音乐的总秒数」按接口说明取**歌曲总时长秒数**；若后端实际期望播放进度秒数，改 `reportPlayState` 里一处取值即可，其余链路不动。
- 暂停后恢复播放不算一次新的「切歌 / 播放歌曲」，本版不额外上报。
- 你附的接口文档解析服务报「请求失败」，沙盒直连该域仍 403，**没读到接口返回示例、未做实机联网验收**，以 CI 编译＋签名校验为准。建议开网络日志确认切歌时出现一条 `/relay/play/state/submit?id=…&progress=…` 与 `提交播放状态 … -> 成功`。
- 26.12.58 及更早改动全部保留。
