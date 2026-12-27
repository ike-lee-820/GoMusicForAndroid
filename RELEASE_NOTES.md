# GoMusic 26.12.61

versionCode 265 / versionName `26.12.61`。**修复播放器在播放列表界面滑到最顶端 / 最低端无法点击歌曲切歌**。

改动前建了回滚点：远端 tag `backup-26.12.60` 与分支 `backup/pre-26.12.61`，均指向 `5e1c514`（26.12.60）。
本版只改 `HigPlayer.kt`、`MainViewModel.kt`（+63 / −35）。

## 真因：贴边 + stretch overscroll 吞掉 Release

`QueueContent` 的 `LazyColumn` 是项目里**唯一没有上下 `contentPadding`** 的长列表（歌词列表有 `vertical = 40/120.dp`，其它歌单/搜索列表也都有 bottom padding）。首尾项正好贴在视口边缘，滑到边界时 Android 12+ 的 stretch overscroll（`EdgeEffect`）会把这次按下的 `Release` 消费掉，`clickable` 的 `waitForUpOrCancellation` 等不到 up，于是不触发 `vm.playIndex(i)` —— **只有第一首 / 最后一首点了没反应，中间一切正常**，与现象完全吻合。

| | 边界 + overscroll + 贴边 | 中段 | 边界 + 已修复 |
|---|---|---|---|
| up 到 clickable | ✗ | ✓ | ✓ |
| 切歌 | ✗ | ✓ | ✓ |

## 修复

1. **首尾留白**：`contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)`，第一首 / 最后一首不再落在 overscroll 生效的边缘区。
2. **关掉该列表的 overscroll**：`CompositionLocalProvider(LocalOverscrollConfiguration provides null)` 包住队列 `LazyColumn`，边界不再吞 tap 的 Release；只影响队列列表，播放器其它滚动（歌词等）不变。
3. **稳定 key**：`itemsIndexed(vm.queue, key = { i, e -> "${e.ssid}#$i" })`。`onTimelineChanged → refreshQueue()` 后无 key 的 `itemsIndexed` 按位置复用旧组合，边界处点击可能落到上一轮的条目；`ssid#index` 形式让重复 ssid、插入歌、队列刷新都保持唯一。
4. **`playIndex` 兜底**：原来 `seekTo(i,0)` 由 26.12.46 的加固层 `Robustness.log(...); throw e` 原样重抛，异常冒到 `clickable` 协程同样表现为「点了没反应」。现在 `idx = i.coerceIn(0, c.mediaItemCount - 1)`、空队列直接返回、`runCatching` 记日志不再冒泡。

## 等效验证

| 组 | 结果 |
|---|---|
| 机制复现 | 旧：顶端/底端失败、中段正常；新：三处全成功 ✅ |
| 边界防护 | 旧版确认无 padding / 无 key / 未关 overscroll；项目其它 8 个文件本就有 `contentPadding` ✅ |
| 稳定 key | `nm:1#0`、`nm:1#1`、`nm:2#2`、`ins:666666666666#3` 全唯一 ✅ |
| 索引钳制 | 10 首时 -1→0、50→9；0 首返回；异常不冒泡 ✅ |
| 既有功能 | 播放模式 / 清空 / 删除 / 跑马灯 / 信息区 / 控制栏 / 切歌上报全保留 ✅ |
| 完整性 | 括号平衡与基线一致 ✅ |

## 说明

- `LocalOverscrollConfiguration` 在 Compose BOM 2024.10.01（Foundation 1.7）下是 `@ExperimentalFoundationApi`，已在 `QueueContent` 上 `@OptIn`。
- 关掉的是**队列列表**的拉伸回弹动画，不影响滚动、fling、进度条与播放器其它手势；歌词列表的 overscroll 行为保持原样。
- 沙盒直连仍 403，**未做实机手势 / 画面验收**，以 CI 编译＋签名校验为准。建议实机把播放列表滑到顶、滑到底，各点第一首 / 最后一首确认能切歌。
- 26.12.60 及更早改动全部保留。
