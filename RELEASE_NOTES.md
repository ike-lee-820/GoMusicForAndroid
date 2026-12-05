# GoMusic 26.12.16

基于 26.12.15。只修歌手页三件事：删顶部切换按钮、全量列表触底翻页、第二次打开没图。versionCode 220 / versionName `26.12.16`。

## ① 顶部切换按钮删掉，入口移到热歌 / 专辑区下方

26.12.15 加的「概览 / 所有歌曲 N / 所有专辑 N」三个胶囊按钮整块删除（`ArtistViewTabs` 函数与调用点一并移除）。概览保持原样：大头像、播放/随机、热门歌曲、专辑横排、关于、相似歌手。

入口改成两个**区内的文字链**：

- 热门歌曲列表下方「查看所有 N 首歌曲 ›」
- 专辑横排下方「查看所有 N 张专辑 ›」

点击后进入独立全量列表页，顶部只有一行「‹ 返回」+ 计数，没有任何切换控件。

**顺带修了一个让入口消失的 bug**：旧条件是 `songs.size > 20` / `albums.size > 10`，而 `NM_PAGE_SIZE = 20` —— 歌手页第一页正好 20 首，「查看所有歌曲」永远不显示，这正是这次要「在下方热歌加入查看所有歌曲」的原因。现在 `songs.isNotEmpty()` / `albums.isNotEmpty()` 就显示。

## ② 滑到底继续请求下一页

26.12.15 的全量列表只是把当前已加载的 `songs` / `albums` 平铺出来，**没有任何触底监听**，所以滑到底就停住、不请求下一页（专辑尤其明显）。现在新增 `ArtistFullListPager`：

- `rememberLazyListState` + `derivedStateOf { last >= totalItemsCount - 3 }` 判触底；
- `LaunchedEffect(atBottom, count, mode)` 触发 `vm.loadMoreNmPage(0)`（歌曲）/ `vm.loadMoreNmPage(1)`（专辑）；
- 守卫 `canPage && hasMore && !nmPageLoadingMore`，加载中不重复发、已到底不发、没滑到底不发、本地歌手页（本来就全量）不发；
- key 带 `count`：新页回来列表变长会重新判定，能一页接一页继续往下翻，不会「不请求了」；
- 底部一行状态：加载中转圈 / 「上拉加载更多…」/「已显示全部」。

`loadMoreNmPage` 本身不动（歌手歌曲页与专辑页各自维护 offset / hasMore），但翻到的新页现在会**写回详情页缓存**，第二次打开不必从第一页重来。

## ③ 第二次打开歌手页无法加载图片

根因在详情页缓存：`nmPageCache` 只存 `Pair<List<Song>, List<Group>>`。第一次进歌手页时真实头像由 `artistDetail` 异步填进 `nmPageCover`；从歌手页点进专辑、再返回时 `ensureNmPage` 发现 `nmPage` 已经是专辑 → 重新 `openNmGroup` → **命中缓存直接 return**，而 `nmPageCover` 在函数开头已被重置成 `null`（歌手页刻意不沿用歌曲封面），缓存里又没有封面 → `AppleNmDetailPage` 退到 `s.cover`，若该入口没带封面就是整块灰图；专辑页的歌手名副标题同理丢失。

现在缓存升级为 `NmPageSnapshot(songs, albums, cover, subtitle)`：

- 两次写入快照时把当时的 `nmPageCover` / `nmPageSubtitle` 一并存下；
- 缓存命中时恢复封面与副标题，并正确还原 `nmPageSongOffset / nmPageAlbumOffset / hasMore`；
- 快照仍没封面（第一次没等详情返回就退出）时，后台补一次 `Netease.artistDetail(id)` 取头像并写回缓存，不改布局；
- `loadMoreNmPage` 成功后用当前快照 `copy` 写回，避免覆盖期间新翻的页；
- `AppleNmDetailPage` 的封面再加一层兜底：`nmPageCover → s.cover → 已加载歌曲的 coverUrl`，保证不会出现整块灰图。

## 保留与取舍

26.12.15 的平板 IME configuration 判定、搜索歌单保留、首屏 7 路并发 + 加载动画、歌单强同步「以本地为准」、26.12.14 的逐份接力弹簧、26.12.13 的阻尼弹簧与行距设置全部不动。全量列表里点专辑仍直接进专辑详情，点歌曲仍是原来的带序号行（播放/菜单逻辑不变）。本地歌手页没有网易云分页接口，`canPage=false`，全量列表照常展示但不发翻页请求、底部显示「已显示全部」。

等效验证 4 组：缓存恢复封面（旧 None → 新真实 URL）、触底翻页六种场景的 kind 分派与守卫、20 首时入口可见性（旧 False → 新 True）、翻页写回缓存后第二次打开保留 40 首。

## 说明与限制

`mapi.myocd.de5.net` 及本次附带接口 / 图片地址在沙盒仍返回 403，本地 Gradle 分发包同样 403，本次**未做实机联网 / 画面验收**，以 CI 编译＋签名校验为准。触底阈值是「倒数第 3 个 item 可见」，翻页能否继续取决于接口是否继续返回新页；`artistAlbums` 第一页不足 20 张时 `hasMore=false` 属正常到底。26.12.15 及更早的全部改动保留。
