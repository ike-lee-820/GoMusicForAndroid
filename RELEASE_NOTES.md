# GoMusic 26.12.50

versionCode 254 / versionName `26.12.50`。**修系统返回「按一次连退两层 / 重复」**。

> 先说清两个「重复」：26.12.49 修的是**插入歌重复 ssid 导致点击跳转专辑/歌手闪退**（索引条目与 pool 里同一条 `ins_` 拼两遍）；本版修的是**系统返回被重复分发导致连退两层**。两者是不同问题，26.12.49 的修复在本版完整保留。

## 真因：重叠的返回入口 + 重复的关闭职责

26.12.48 为了把系统返回改成「界面返回」，在 `MainActivity` 挂了两层 `BackHandler`：

- **A 高优先级**（`MainScreen` 之后注册）：`enabled = vm.hasBareOverlay`，管更新弹窗 / 录制历史；
- **B 兜底**（`MainScreen` 之前注册）：`enabled = true` **恒开**，调 `vm.onSystemBack()` 逐层回退。

两个问题叠着：

1. **职责重复**：`onSystemBack()` 第一步也调 `closeBareOverlay()`，与 A 层是同一件事的第二份实现；B 又与 MainScreen 四个局部 handler 在「播放器 / 栈 / 全量视图」状态上概念重叠。
2. **重复分发**：部分 ROM / 预测式返回把**同一次物理返回连着分发两次**，`OnBackPressedDispatcher` 每次都从最上面重新遍历 → 弹窗连关两个、栈连 `pop` 两层、非首页 Tab 一次直接跳到退出、首页重复 `finish()`。

## 改法

**① 单次返回闸门** —— `MainViewModel.claimBack()`：以 `SystemClock.elapsedRealtime()` 记上次消费时刻，**150ms 内的第二次回调直接吞掉**（不 `finish`、不连退）。A、B 以及 `MainScreen` 四个局部 handler **共六处**全部先过这道闸，一次物理返回全局只消费一次。六处共用同一状态，互不冲突（dispatcher 一次只会调最上面那个 enabled callback）。

**② 兜底不再恒开** —— 新增 `hasMainBackHandler`（`showPlayer || stack 非空 || currentNmFullView != 0`，即 MainScreen 四个局部 handler 会接管的三种状态）与 `canSystemBackFallback`（`!hasMainBackHandler && !hasBareOverlay`）。B 的 `enabled` 从 `true` 改为该条件，**只在没有任何更高层 handler 会响应时启用**，消除重叠。第一界面仍必然为 true，所以「第一界面按返回即退出」不变。

**③ 去掉重复关闭路径** —— `onSystemBack()` 首行由 `if (closeBareOverlay()) return true` 改为 `if (hasBareOverlay) return true`（只作防御性吞掉，不重复关）；裸覆盖层由 A 层独占。

`GoSheet` / `PlayerCardSheet` / WebView / 录制页等**自带** handler 未改 —— 它们 26.12.48 之前就存在，不是本次重复的新因素。

## 等效验证（状态机，含「重复分发」模拟）

| 场景 | 结果 |
|---|---|
| ① 首页按一次 | `finish()` 退出 ✅ |
| ② 首页重复分发 | 只 finish 一次，第二次被吞 ✅ |
| ③ 搜索 Tab 重复分发 | **只回首页**，不连跳到退出 ✅ |
| ④ 2 层栈重复分发 | **一次只 pop 一层**，后续按 3 次逐层 → 回首页 → 退出 ✅ |
| ⑤ 播放器歌词页重复分发 | **只到封面**，不连着收起 ✅ |
| ⑥ 歌手全量视图重复分发 | **只退概览**，不连着 pop 页面 ✅ |
| ⑦ 更新弹窗 + 录制历史同时开、重复分发 | **只关最上一层的更新弹窗** ✅ |
| ⑧ 更新弹窗盖在播放器上 | 弹窗 → 封面 → 收起 → 退出（不误伤）✅ |
| ⑨ GoSheet 弹层 + 我的 Tab | 先关弹层 → 回首页 → 退出 ✅ |
| ⑩ WebView 页内回退 | `goBack` ×2 → 回首页 → 退出 ✅ |
| ⑪ 正常连按（间隔 300ms） | 仍逐次生效，不被闸门误吞 ✅ |

静态检查：`B < MainScreen < A` 注册顺序不变；Screens 四个局部 handler 闸门数 = 4；A/B 闸门、VM 守卫、条件式兜底齐全；三个文件括号平衡与 26.12.49 一致。

## 取舍与说明

- **150ms 内连按两次返回，第二次会被吞**。这是防「同一次返回被分发两次」的必要取舍；正常人手连按间隔远大于 150ms（验证用 300ms 逐次生效）。
- 26.12.49 的「插入歌重复 ssid」修复（两处合并后统一 `dedupPageSongs`、`ApplePages` 六处列表 key 加位置下标）**完整保留**；若界面上仍看到同名歌曲两次，那是 26.12.47 起「原本歌曲一首不丢」的刻意取舍（同名不同 id 的多 Disc / Live / 不同演唱者会同时显示），请给专辑 id 与两首歌名再按具体条件处理。
- 沙盒直连该域仍 403，**未做实机手势验收**，以 CI 编译＋签名校验为准。建议实机走：搜索页按返回（应只回首页）、详情页连按返回（应逐层退）、更新弹窗按返回（应只关弹窗）。
- 26.12.49 及更早改动全部保留。
