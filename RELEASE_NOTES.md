# GoMusic 26.12.49

versionCode 253 / versionName `26.12.49`。**修复「插入歌曲点击跳转专辑/歌手闪退」**。

改动前建了回滚点：远端 tag `backup-26.12.48` 与分支 `backup/pre-26.12.49`，均指向 `e804104`（26.12.48）。

## 真因：26.12.47 的直接回归

26.12.47 为修「有插入歌曲的专辑会丢失部分原本歌曲」，把 `InsertLib.merge` / `mergeByName` 里的

```kotlin
val rest = cleanBase.filterNot { norm(it.title) in insTitles }
```

改成了只保留 `cleanBase`，然后 `ins + cleanBase`。这一步是对的：**不能再按标题删任何原本歌曲**。但漏了一件事——旧代码那句 `filterNot` 恰好也把 `cleanBase` 里**同一首插入歌自身**删掉了（它和 `ins` 同名），误打误撞避免了重复。

链条是这样的：

1. 点插入歌曲播放 → `playSongs()` 把整份队列写进 `queueSongs` 和 `snapshots`；
2. 点该歌的专辑名 / 歌手名 → 因为 `source = SRC_INSERT`（不是 `SRC_NETEASE`），走 `Screen.Album` / `Screen.Artist` **本地按名字分组页**；
3. `songsForGroup()` 先查 `vm.songs`，查不到就走 `pool = queueSongs.values + nmKnown.values + snapshots.values + downloads…` —— **第 1 步写进去的那首插入歌就在 pool 里**，且 `artist`/`album` 严格相等必然命中；
4. `InsertLib.mergeByName(artist, album, pool…)` 里 `ins`（索引给出）与 `cleanBase`（pool 去重后）**都含同一个 `ins_xxx` ssid**；
5. `ins + cleanBase` → 同一个 ssid 出现两遍；
6. `AppleAlbumBody` / `AppleArtistBody` 的 `LazyColumn` 用 `key = { s.ssid }` → Compose 抛 `IllegalArgumentException: Key "ins_xxx" was already used` → **闪退**。

网易云详情页的 `merge` 同理：缓存快照或翻页残留里混入 `ins_` 条目时也会拼重复。

## 改法

**① 数据源：拼接后整体去重，且一首原本歌曲都不删**

`mergeByName` 与 `merge` 的最后一行改为对**拼接结果**再跑一次 `dedupPageSongs`：

```kotlin
return dedupPageSongs(ins + cleanBase)
// / dedupPageSongs(rest.take(at) + ins + rest.drop(at))
```

`dedupPageSongs` 在 26.12.47 已改成：插入曲库条目按「标题+歌手」去重（索引列多遍仍合并），**网易云曲目只按 id 去接口重复对象、全部保留**。所以这一步只消掉「同一首插入歌自身」的重复，不会碰任何原本歌曲，26.12.47 的修复语义完整保留。

**② UI：列表 key 加位置下标兜底**

`ApplePages.kt` 六处列表（专辑页歌曲、歌手页热门歌曲、专辑横排、相似歌手横排、「查看所有歌曲」全量列表、「查看所有专辑」两列网格）的 key 全部带上 `itemsIndexed` 的位置下标，与 26.12.45 修搜索页时做法一致。今后即使有别的地方再拼出重复 ssid，Compose 也不会崩页。顺手删掉改后不再使用的 `items` import。

本地专辑/歌手页与网易云专辑/歌手页共用这两套 Body，`NmUi.kt` 的歌单列表原本就带位置下标，因此跳转链路全覆盖。

## 等效验证

数据：pool = 2 首**已播放过的插入歌** + 11 首网易云原曲（含 2 首同名不同 id 的「前奏」、1 首与插入歌同名不同歌手的「因为爱情 / 王菲」、1 首同名 Live 版）；索引给出 2 首本专辑插入歌 + 1 首别专辑插入歌。

| 场景 | 修复前（26.12.48） | 修复后 |
|---|---|---|
| 本地专辑页列表 | 15 条，`ins_1` / `ins_2` 各重复 1 次 | 13 条，**零重复** ✅ |
| `LazyColumn` key | `Key "ins_1" was already used` → **闪退** | OK ✅ |
| 网易云专辑页 `merge` | 同样重复 → 闪退 | 零重复 ✅ |
| 网易云原本歌曲 | — | **11 / 11 全在** ✅ |
| 同名不同 id 的「前奏」 | — | 2 首都在 ✅ |
| 与插入歌同名不同歌手 / 不同版本 | — | 都在 ✅ |
| 插入歌位置 | — | 专辑页第 1、2 首 ✅ |
| 歌手页 | — | 25 首原本歌曲全在，插入歌仍第 **21、22** 首 ✅ |
| 索引内同一首列多遍 | — | 仍合并成 1 首 ✅ |
| 3 条完全相同 ssid | 旧 key 闪退 | 新位置 key OK ✅ |

静态检查：两个改动文件的括号平衡与 26.12.48 完全一致；`ApplePages.kt` 已无 `items(` 调用。

## 说明

- 从「我的 / 搜索」等入口点插入歌的**封面**时走的是 `openNmSongAlbum()` 的 `SRC_INSERT` 分支（直接进 `Screen.NmSongs` 详情页），那条链路本就走 `filterNot { isInsert }` 的缓存快照，不受本次重复影响；本次修的是**点专辑名 / 歌手名**进的本地分组页，以及 `merge` 拼接残留的通用风险。
- 位置 key 会让列表插入/重排时少一点动画，与 26.12.45 搜索页的取舍一致。
- 沙盒直连该域仍 403，**未做实机手势/画面验收**，以 CI 编译＋签名校验为准。建议实机走一遍：播一首插入歌 → 点专辑名 → 应正常进专辑页且不闪退；再点歌手名 → 正常进歌手页。
- 26.12.48 及更早改动全部保留。
