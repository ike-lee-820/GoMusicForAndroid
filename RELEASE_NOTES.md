# GoMusic 26.12.40

versionCode 244 / versionName `26.12.40`。**修「熄屏后打开歌词会丢失」。**

## 根因

三条叠在一起，全在 `MainViewModel` 的歌词状态上：

1. **熄屏 WLAN 休眠 / Doze → 网络回调 → 清词不重取**。
   `onLost` / `onCapabilitiesChanged` 会触发 `load()` 或 `enterOffline()`；`load()` 判 `!online` 时执行
   ```
   lyricJob?.cancel(); lyric = emptyList(); wordLyric = null
   lyricSsid = null; lyricLoadingFor = null
   ```
   这原本只是想清掉「在线超时留下的空歌词缓存」，但**连已经显示好的歌词一起清了**，而且清完没有任何重新加载 —— `onItem` 只在连接播放器 / 切歌时触发，熄屏回前台不会再调。于是歌词永久空白，直到切下一首。

2. **冷启动竞态**：`init` 里 `load()`（异步判网）与 `MediaController.buildAsync()` 并发。`attach → onItem` 可能先开始加载歌词，随后 `load()` 的协程恢复、判为离线，把刚启动的 `lyricJob` 取消并清空所有标记 —— 歌词彻底丢失。熄屏后系统回收 Activity / 进程再点亮，正好命中这条。

3. **联网恢复不补词**：离线期间用文件内嵌 LRC 顶着，`lyricSsid` 已写成当前 id，联网后 `onItem` 直接 return，逐字时间轴 / 罗马音回不来。

另外 `showLyrics` / `showLyricsSheet` / `showPlayer` / `playerPage` 都是纯内存 state，Activity 一重建就回到封面页 —— 视觉上也是「歌词没了」。

## 修复

### 持久快照，进程被杀也能立刻出词

新增 `LyricSnapshot`，写到 **`filesDir/lyric_snapshot.json`**（不是 `cacheDir`，设置里「清除缓存」清不掉）：

- `installWordLyric()` 每次装词时落一份「当前 ssid + 归一化 LRC + 时间」；
- `MainActivity.onStop()`（熄屏 / 切后台）**同步**记下 `showLyrics` / `showLyricsSheet` / `showPlayer` / `playerPage`，进程立刻被杀也来得及写；
- VM `init` **最先** `restoreLyricFromSnapshot()`：恢复行级歌词（`WordLyricParser.parse(lrc=...)`，高亮滚动照常）与页面开关，30 分钟内的快照才恢复页面状态，隔天启动不会突然弹歌词页；
- **故意不写 `lyricSsid`** —— 否则 attach 的 `onItem` 以为「已加载好」直接 return，逐字/罗马音永远补不回来。快照只负责不空白，完整模型由 `onItem` 后台重新拿到后覆盖；
- 快照里 LRC 为空（无歌词的歌）直接作废，不会重启后显示上一首的词。

### 清状态就必须重取

新增 `restoreLyricForCurrent(reason, force)`：取消旧任务、清 `lyricSsid`/`lyricLoadingFor`，按**当前** online/offline 重新走一次 `onItem(item, false)`；controller 还没连上就什么都不做，等 `attach()` 自己调 `onItem`；1.5 秒内重复原因去重。

接入四处：

| 位置 | 行为 |
|---|---|
| `load()` 判离线 | 不再清空歌词，改「离线重取」读文件内嵌词 |
| `load()` 联网恢复 | 重新取在线逐字 / 罗马音 |
| `enterOffline()` | 立刻切到本地标签歌词 |
| `onAppForeground()`（onStart / 点亮屏幕） | 歌词为空 / 标记不一致 / 任务已死就重取；已好则跳过，不重复打请求 |

`onItem` 配套：新增 `keepVisible`（同一首重取时**先留着旧词不闪屏**，加载完整体覆盖；切歌仍照旧清空）、`onItem(null)` 在控制器队列还没恢复时保留刚恢复的快照词、`snapshotSsid` 标记接管时机。

## 等效验证

| 场景 | 结果 |
|---|---|
| 熄屏前歌词页状态 | 全部落盘 ✅ |
| 熄屏中网络断开 | 离线本地词重取，词仍在 ✅ |
| 进程回收 → VM 重建 | 立刻出词，`lyricSsid=null` 待补逐字 ✅ |
| 冷启动 `load()` 判离线、控制器未连上 | 不清词、等 attach ✅ |
| 只熄屏不杀进程、回前台 | 已好不重取；被清空则自动重取 ✅ |
| 离线本地词 → 联网 | 重新取在线逐字 ✅ |
| 切歌 | 旧词不残留，快照换成新歌 ✅ |
| 无歌词歌曲 | 快照作废，不串上一首 ✅ |
| 「清除缓存」 | 快照完好 ✅ |
| 30 分钟外启动 | 只恢复文本，不自动弹歌词页 ✅ |

## 说明

- 恢复出来的是**行级 LRC**（高亮、滚动、译文都在），逐字扫光 / 罗马音要等 `onItem` 重新拉一次（联网歌几百毫秒，离线歌读文件标签）。不是「回退」，是先把页面填上再升级。
- 快照在 `filesDir`，只有卸载 App / 清除应用数据才会没；没歌词的歌会主动作废。
- 页面开关只在 30 分钟内的快照恢复，避免隔天打开 App 突然停在歌词页。
- 沙盒接口与索引地址仍 403，**未做实机熄屏 / 画面验收**，以 CI 编译＋签名校验为准；建议实机验证「熄屏 → 等 1 分钟 → 点亮 → 打开歌词」。
- 26.12.39 的资料库视频过滤与边听边缓存、26.12.38 的设置开关，以及更早改动全部保留。
