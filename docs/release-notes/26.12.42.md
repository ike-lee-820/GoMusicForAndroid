# GoMusic 26.12.42

versionCode 246 / versionName `26.12.42`。**插入曲库音质不再固定，直接按索引给的档位显示。**

## 问题

你给的例子里 `playLinks` 只有 `standard / higher / exhigh / lossless / hires`，`audioQuality` 给了对应中文名。但 App 里几处仍在用写死的固定档位表：

| 位置 | 旧行为 |
|---|---|
| 播放器「音质」子页 (`HigPlayer`) | `NM_LEVELS.forEach` —— 10 档全列，`jymaster`、`sky` 这些插入歌根本没有的也显示 |
| `QualityMenu` | 插入歌 `InsertLib.levels(...).ifEmpty { NM_LEVELS }`，空档位时退回全档 |
| 下载弹窗（全是插入歌） | `NM_LEVELS.filter { it in insLevels }` —— 索引给的 `source` / `max` / `ultra` 这类私有档**会被吞掉**，只剩 NM_LEVELS 里那几个 |
| 「仍按常用档位下载」 | `NM_LEVELS.take(5)` —— 又列一遍固定 5 档 |
| 档位名 | 插入歌用 Range 探测出的 `12.3M · 192k/32f`，不是索引里的「无损 / Hi-Res」 |

## 改法

**档位唯一来源 = 索引 `playLinks` 的键**。`InsertLib.levels()` 只把 keys 按已知顺序排一下，不补任何档位、不按 `NM_LEVELS` 过滤：

- 播放器音质子页、`QualityMenu`、下载弹窗、「常用档位」兜底全部改用它；
- 插入歌 `qualitiesAbsent` 不再参与置灰（列表本身就是实际有的）；
- `levels()` 为空时菜单就是空的，**不再退回 `NM_LEVELS`**；
- 含 `source` / `max` / `ultra` 的旧索引照样完整列出。

**档位名直接看索引 `audioQuality`**：新增 `InsertLib.levelLabel(ssid, lv)` / `levelLabelOf(...)`，返回「标准 / 较高 / 极高 / 无损 / Hi-Res」，索引没写标签就显示档位 key 本身。不再用 `nmLevelLabel`（那是网易云固定码率名），也不再显示 Range 探测规格。

**探测全停**：`probeInsertQualities()` 改成空实现，切歌、打开音质菜单、打开下载弹窗都不再对每条直链发 Range 请求 —— 索引就是唯一真相，也少一批网络请求。进度条下方当前音质、下载弹窗标签同步改成索引中文名。

**切换档位真正生效且不串味**：新增会话内 `insertLevelState`：

- `curLevel` 对插入歌只认 `InsertLib.levels()` 里有的档位，全局 `nmLevel=jymaster` 时自动落到索引第一档，不会高亮一个不存在的档位；
- `updateQuality()` 对插入歌唱会话 state 并写进 uri `nl`，PlaybackService 据此 `playUrlWithLevel` 取对应直链；即使档位不在 `NM_LEVELS`（`source` / `max` / `ultra`）也能切；
- **不写 `prefs.nmLevel`**，网易云音质设置不被污染；`toItemLevel()` 给初始播放 uri、`PreCache` / `ListenSave` 的档位参数同步跟随。

**网易云音质绝对正确，一行未动**：`NM_LEVELS`、`nmLevelLabel`、`availableLevels`、`updateQuality` 非插入分支、混合选中下载仍走 `nmLevelLabel`。

## 等效验证

| 场景 | 结果 |
|---|---|
| 本次例子 5 档 | 菜单/下载只列这 5 档，`jymaster`/`sky` 等不出现 ✅ |
| 含 `source`/`max`/`ultra` 的旧例子 | 8 档完整列出，不被 `NM_LEVELS` 吞 ✅ |
| 标签 | 标准/较高/极高/无损/Hi-Res，自定义档中文名直出 ✅ |
| 下载弹窗 + 常用档位兜底 | 只列索引档位 ✅ |
| 全局 nmLevel=jymaster 播插入歌 | 自动落到 standard，切换 hires / ultra 生效且 `prefs.nmLevel` 不变 ✅ |
| 网易云 `curLevel` / 切档 / NM_LEVELS | 原样 ✅ |
| 混合选中下载 | 仍以 `nmLevelLabel` 为准 ✅ |

## 说明

- 索引里 `audioQuality` 没写中文名的档位会显示档位 key（如 `source`），不编造音质；补齐索引里的标签即可显示中文。
- 缺档降级播放仍保留：请求某档而 `playLinks` 没给时 `playUrlWithLevel` 会向相邻档找一条可用直链，进度条下方显示的是**实际命中**那档的索引名称。这是内部容错，不额外显示档位。
- 沙盒直连该域仍 403，**未读取真实索引、未做实机画面/播放验收**，以 CI 编译＋签名校验为准。
- 26.12.41 的插入索引注释解析 / 歌词链接、26.12.40 的熄屏歌词快照，以及更早改动全部保留。
