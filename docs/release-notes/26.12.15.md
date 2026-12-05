# GoMusic 26.12.15

基于 26.12.14。五组修改：平板搜索输入法闪退、搜索歌单、歌手/专辑页加载、歌手页全量列表、歌单全面强同步（含「我喜欢的歌曲」）。versionCode 219 / versionName `26.12.15`。

## ① 平板打开搜索，输入法立即闪退（应用还在）

根因不在输入框本身：`SearchPage` 用 `BoxWithConstraints` 里的 `maxWidth > maxHeight * 1.15f` 判横屏，而 Manifest 是 `adjustResize` + `setDecorFitsSystemWindows(false)`。平板上 IME 一弹出，窗口可视高度骤减 → `maxHeight` 变小 → `land` 在键盘弹出瞬间**翻转**（分屏 / 接近方形的窗口尤其明显，等效验证 1000×900 → 键盘后 false→true），`header()` 从「双栏侧列」被移到「单栏顶列」，`BasicTextField` 节点销毁重建，IME 收到变化的 `EditorInfo` / `restartInput` 后进程崩溃（应用进程不受影响，所以只有输入法消失）。

现在改用 `LocalConfiguration.current` 的 `orientation` 与 `screenWidthDp / screenHeightDp` 判定并 `remember` 住：软键盘不改变 configuration，布局树在键盘弹出时保持稳定，`EditorInfo` 不再反复变化。`sideWidth` 仍用实际 maxWidth，视觉不变。

## ② 无法搜索歌单

`searchPlaylistGroupsAsync` 本身没问题，结果被自己抹掉了：`searchAllStream` 每路回调都用 `Netease.Aggregate(newSongs, newAlbums, newArtists)` **3 参重建**，而 `playlists` 是第 4 个带默认值的字段 → 每次歌曲/专辑/歌手回来都把已到的歌单结果重置为空；`enrichSearchCovers` 补封面时也犯同一个错。修为始终携带 `cur.playlists`（含 fallback 构造与缓存命中后补查的路径）。等效验证：旧链路 4 张歌单 → 0，新链路三路交错回调后仍为 4。

## ③ 歌手/专辑页加载太慢：所有请求同时发 + 加载动画

首屏本来就有多个 `launch` 并行，但 `albumArtist(id)`（专辑页歌手名）要等 `bundle` 回来才另起一轮，白等一个 RTT。现在把它并入 `openNmGroup` 第一波 `coroutineScope`：歌曲 / 歌手详情 / 专辑列表 / 专辑歌手同一波并发；歌手页的「简介 / 关注 / 相似歌手」由同页 `LaunchedEffect` 的 `loadArtistPage` 同时启动（其内部已 3 路 async），专辑页简介同理，共 7 路互不串行等待。首屏 `nmPageLoading && songs.isEmpty()` 时显示 `CircularProgressIndicator`，不再白屏干等；写回 Compose state 统一放回主线程。

## ④ 歌手页：所有专辑 / 所有歌曲列表

新增「概览 / 所有歌曲 N / 所有专辑 N」三视图切换：

- **概览**：热门歌曲仍 20 首，「显示全部」改成「查看所有 N 首歌曲 ›」跳到全量列表；**删除原来重复的「专辑」LazyRow**，只留一个「专辑 · N 张」横排，超过 10 张给「查看所有 N 张专辑 ›」。
- **所有歌曲**：全量 `itemsIndexed(songs)`，不再受 20 首限制。
- **所有专辑**：两列网格展示全部专辑，点任意一张直接进专辑详情页（即「专辑列表允许点击详情浏览全部」）。

## ⑤ 所有歌单强制与网易云同步

**进入 app / 强制刷新**：`MainActivity.onStart()` → `vm.onAppForeground()` → `syncNmPlaylists(quiet=true, force=true)`（30s 节流，避免权限弹窗/设置页往返刷请求）；设置里「强制全部同步」原本就走 force。规则按你要的三条：

- 网易云没有的本地歌单 → `playlistCreate` + 上传全部歌曲 + 回填 nmId；
- 网易云有、本地没有的 → 下载成 `Playlist` 落到本地；
- 两边都有的 → 曲目取并集，本地独有补传云端、云端独有补回本地，并写回本地；顺序用 `songOrder` 对齐。

**其余时间一律以本地为准**：新增 `reconcilePlaylistToCloud(id)`，任何本地改动都对账整张云端歌单——本地有云端没有 → add，云端有本地没有 → del，顺序按本地列表对齐。覆盖：更改封面、歌曲顺序、加歌、删歌、删除歌单、重命名、还原字符导入、资料库新建、普通新建歌单。导入的还原字符歌单与资料库新建歌单现在也会 `uploadLocalPlaylist` 在云端建出来。安全兜底：**云端曲目拉取失败（返回空）时只 add / 对齐，绝不误删整张云端歌单**；`songOrder` 只在全部曲目都能映射到网易云 id 时发，避免半份顺序挤掉别的歌。

**只有「本地资料库歌曲且没有在线 id」不参与线上同步**：`resolveUploadId` 对 `dev:` 先查 `Song.nmId` / `localMeta.nmId`，查得到就正常上传，查不到才返回 0；非 `dev:` 的下载/导入歌曲也补用了文件标签里的 `nmId`。**「我喜欢的歌曲」同理**：本地红心增删改走 `syncFavToCloud` 增量同步 + `pendingUnlike` 重放，强同步时与云端红心取并集、本地删过的用 unlikeBlocked 排除，本地资料库无 id 的红心不会上传。收藏 / 订阅歌单（`cloudReadOnly`）网易云不允许写，保持本地可编辑、云端不同步。

等效验证：旧搜索链路抹掉歌单 4→0、新链路交错回调保住 4；对账四种场景（互有多余 / 一致 / 云端拉取失败 / 本地全删）的 add/del/order 均正确且失败不误删；四类歌曲的上传映射符合「只有无在线 id 的资料库歌曲跳过」；平板分屏尺寸下旧判定 false→true 会翻转、configuration 判定稳定。

## 说明与限制

`mapi.myocd.de5.net` 及本次附带的接口 / 图片地址在沙盒仍返回 403，本地 Gradle 分发包同样 403，本次**未做实机联网 / 画面验收**，以 CI 编译＋签名校验为准。强同步与本地对账都要求已登录网易云且 `nmOn` 开启；离线时跳过并把本地改动留在队列，联网后重放。前台强同步带 30s 节流（短时间切出去再回来不重复打全量请求），手动「强制全部同步」不受节流限制。「所有专辑 / 所有歌曲」展示的是当前页已加载的曲目（歌手页支持触底翻页，翻到底后全量视图同步包含新页）。26.12.14 及更早的全部改动保留。
