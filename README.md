# GoMusic Android

根据《GoMusic 界面设计与 API 文档》实现的原生 Android 客户端（Kotlin + Jetpack Compose + Media3）。

**26.11.95：已彻底断绝与旧曲库源站（`gomusic.myocd.de5.net` / `/api/*`）的联系。**
在线曲库只接网易云接口（`https://mapi.myocd.de5.net`），其余内容全部是设备本地音频、
已下载文件与还原字符导入的歌单。应用内不再有任何指向旧源站的请求、常量或音源兜底。

## 已实现
- 歌曲 / 专辑 / 歌手 / 歌单 四个标签，各自搜索
- 专辑页、歌手页（简介展开、专辑/歌曲切换）、歌单页（拖动排序）
- 迷你播放栏、全屏播放页（封面模糊背景、跑马灯、三行歌词、进度条拖动气泡）
- 歌词页（当前句居中高亮，手动滑动 3 秒内不自动居中，点击跳转）
- 播放列表弹层（拖动排序、移除，打开时自动定位到当前播放歌曲）、播放模式（列表循环/随机/单曲）、倍速 0.5×–2×、音质切换
- 后台播放策略（设置里可切换）：允许被打断（默认，系统音频焦点）/ 仅通话暂停 / 始终播放（不被任何应用打断）
- 右上角「设置」：主题色（跟随封面取色 Palette / 预设 / 自定义）、连接状态与重试、下载管理
- 播放次数排行、本地歌单、分享链接（`/?s=` `/?p=alb` `/?p=art`，并可用这些链接打开 App）
- 下载：点下载先弹窗查询并选音质。`Download/GoMusic/音乐/` **只输出一个音频文件**（无损档为 .flac）：歌名 / 歌手 / 专辑 / 实际档位 / 网易云 id / yrc 逐字歌词 / lrc 歌词 / 译文 / 专辑封面全部合并进这个文件的 FLAC VORBIS_COMMENT + PICTURE（MP3 为 ID3v2.4），换设备拷走这一个文件，其它播放器也能读到。可在「设置 → 已下载」查看、播放、删除
- 26.12.25：① **搜索禁止显示本地结果**：`localMatch()` 以前先取 20 条本机扫描歌曲铺在搜索页，现在搜索聚合只出「插入曲库（按 level 升序置顶）+ 网易云在线结果」，本机音乐仍留在资料库 / 我的；缓存命中分支也保留 `ins_` 条目。② **插入曲库真正插入**：`refreshInsertLib()` 以前把「逐首按歌名查网易云」放在 `prefs.insertLibRaw = raw` 之前，任一请求抛异常 / 协程取消，索引原文永远写不进 Prefs，刚解析出的歌一次都没进曲库 —— 于是「依旧不会插入」且「每次启动都要加载」。现在顺序反过来：解析成功**立刻落盘 + 立刻重建曲库**，补全失败也不影响插入，整段 try/finally 兜底；逐首查询整个移除，改为按**去重后** albumId / artistId 各查一次（最多 40+40），查过的写 `m_a_<id>` / `m_r_<id>` 标记，重启零请求。`InsertLib.parse` 放宽：修单引号 / 漏逗号 / 尾逗号 / BOM 的宽松 JSON，按 id 索引的 map 混进 `version` 之类标量也不再整份判空（旧版要求所有 value 都是对象）；`source / max / ultra` 三档补进 KNOWN。③ **每次启动都加载**：`autoInsertLib()` 无条件 `InsertLib.ensure(app)`，`buildLocalLibrary()` 每次重建也先对齐持久化索引，网络刷新仍按「索引为空 / 6 小时」节流。④ **专辑图片等信息**：按去重 id 补专辑名 `a<id>`、专辑封面 `c<id>`（`/album` 不给 picUrl 时用歌手专辑列表兜一次）、歌手名 `r<id>`，补完再重建一次曲库让搜索与专辑页立刻有图有名字。⑤ **插入专辑页面**：新增 `InsertLib.mergeByName()`，本地按名字分组的专辑 / 歌手页也按 level 插入；网易云专辑 / 歌手详情页的 `merge(kind,id)` 保留。⑥ **所有在线歌曲无法播放**：网易云分支不再把 `http://` 强升 `https://`（只支持 http 的 CDN 会 403；清单已开明文、`setAllowCrossProtocolRedirects(true)` 自动跟随重定向）；Referer / UA 一律带上，以前只在「已登录」时带，未登录用户拿到地址全被 403；`LocalDirectDataSourceFactory` 在 SimpleCache 损坏 / 磁盘满时自动降级直读网络，避免所有在线音源一起打不开。另外移除启动时对每首插入歌并发打 `/cloudsearch` 的请求风暴（同一服务端被限流时在线取地址会全失败）
- 26.12.24：**本地音乐元信息内嵌歌词（LRC）能读出来了**。根因是四层叠加：① `tagLyrics()` 读「容器头尾标签」那一层写着 `rec != null`，资料库扫描出来的歌没有 `DownloadRecord`，整段跳过，`localLyrics()` 也 `rec ?: return ""`；② `LocalAudio.songOf()` 的 `MediaMetadataRetriever.setDataSource(Context, Uri)` 在部分 ROM 对 `file://` 抛异常就直接 `return null`，扫描阶段连标签都不解析，且 `LocalLibrary` 退回 hashCode 生成另一个 ssid，播放时按稳定 id 找 `devlyric` 缓存永远对不上；③ `TagLyrics` 的 Ogg 找的是 `\x01vorbis`（identification header）而不是 `\x03vorbis`（comment header），OGG 里内嵌 LRC 解析为空；④ `HEAD_LIMIT=1.5MB` 对带大封面的 ID3v2 不够，`LYRIC_KEYS` 又是精确匹配，WMA `WM/Lyrics`、`LYRICS:ENG`、`----:com.apple.iTunes:LYRICS`、罗马音/译文轨全漏。修复：新增 `audioRefOf/fileOf` 让**没有下载记录**的本地歌也按 audioUri 读容器六轨，`LocalAudio.cacheEmbedded()` 统一「六轨 + 同名 .lrc + 归一化 + 写稳定 ssid 缓存」，`songOf` 三级 setDataSource 且解码失败也返回 Song（`withLyrics=false` 供全盘扫描跳过重读），`LocalLibrary` ssid 统一 `LocalAudio.stableSsid`；`TagLyrics` 扩到 8MB/2MB 窗口、修 Ogg marker、`lyricTrack()` 归一化 22 种 key、新增 ASF/MP4 自由格式解析、`all()` 六轨与 `read()` 统一入口、`content://` 增加 `openInputStream` 兜底；设备本地播放把内嵌 LRC 当保底，在线逐字覆盖后也不丢，无在线词时用 `LyricRaw` 退化成行级逐字模型照样滚动
- 26.12.23：① **详情页退出层级修正**：歌手页「查看所有歌曲/专辑」的 `fullView` 从页面局部 `remember` 提升到 VM，按 `kind/id` 持久保存；`TopBar` 返回与系统返回统一走 `popPage()` —— 处于全量列表时按返回先退回概览（以前直接把整个歌手页 pop 掉），从「所有专辑」点进专辑详情再返回会**回到原来那个列表**（以前只退到歌手页概览）；同 kind/id 不再重复压栈。② **插入曲库真正插入**：拿到 index.json 后对**每一首**用歌名（+已有歌手名）走 `cloudsearch` 在线查询，补全真实 `albumId / artistId / 专辑名 / 歌手名 / 标准歌名 / 封面`，分批 6 首并发、结果以 `s<id>` 持久化到 `insertLibNames`（重启/离线还原），json 里的 `"000"` / 空 id 一律用真实 id 覆盖；同时补 `a/r/c` 键、别名搜索。搜索时插入歌曲按 `level` 升序置于结果最前且不受本机 20 条截断，搜歌名/歌手名/专辑名/在线标准名都能命中；专辑/歌手详情页首次加载与缓存命中都按 level 合并。③ **继续根治炸音**：插入曲库直链**不再把 http 强升 https**（只支持 http 的自建源会返回 403/HTML，被当音频解就是持续爆裂）；`DefaultAudioSink` 显式关闭 offload 与 `AudioTrack PlaybackParams`（倍速改由 PCM 链处理，避开设备 DSP 对 192kHz float 的重采样）；`disableAudioOffload` 改用 `declaredClasses` 找 Builder 提高命中率；本地 `file://`/`content://` 音源**绕过 SimpleCache**（几百 MB 高位深 WAV 边播边写缓存会错位）；`PcmDirectAudioProcessor` 把采样率钳到设备 AudioTrack 原生值，用整数倍抽帧（每组取第一帧，**不对样本做任何运算**）同步降输出采样率 —— 时长/音调不变、位深/电平/样本值一个 bit 不改，普通 44.1/48kHz ratio=1 链路零变化
- 26.12.22：① **资料库能扫到本机音频了**：根因是 Manifest 里根本没有读存储权限 —— MediaStore 查询恒为空、File API 也读不到公共目录；旧扫描还只遍历 6 个固定公共目录 / 6 层 / 6000 文件。现在补齐 `READ_EXTERNAL_STORAGE(maxSdk 32)` / `READ_MEDIA_AUDIO` / `MANAGE_EXTERNAL_STORAGE`（所有文件访问权限）+ `requestLegacyExternalStorage`，启动自动申请读权限，资料库页本会话自动引导一次系统「所有文件访问权限」设置，授权回来 / 首次拿到读权限 / 回前台权限变化时自动全盘重扫。② **完全扫描所有文件**：从 `/storage/emulated/0`、`/sdcard`、`/storage` 下每一个卷（外置 SD 卡）、App 私有内外目录出发递归所有子目录，取消 6 层深度与 6000 文件上限（仅保留 40 万条目 / 64 层防软链环），逐目录 try/catch 容错；MP3 / WMA / WAV / APE / FLAC / OGG / AAC 全部识别（另含 m4a/opus/aiff/dsf/wv/tta 等），元信息走「容器标签 → 系统解析 → 直接路径 `setDataSource(path)` → 文件名」四层兜底，封面同源，空值归「未知」。缓存策略保持 26.12.9（启动读缓存→全量扫描→写缓存，之后仅手动刷新 / 下载完成 / 手动导入增量）。③ **继续修炸音**：新增 `PcmDirectAudioProcessor` 挂在音效链首，24/32-bit（含 32-bit float）**原样直出、不降位深、不降幅、不削波**，只把 NaN/±Inf 这类非音频样本置 0；输出格式与输入完全一致，阻止 media3 内部 float→16bit 的整数 wrap（>0 dBFS 溢出即爆裂声）；显式 `setEnableFloatOutput(true)`，反射探测并**禁用 audio offload**（offload DSP 对 192kHz/32float 支持极差），96MiB 高码率缓冲保留
- 26.12.21：① **24/32bit 直出不降幅**：撤销 26.12.20 的 `PcmGuardAudioProcessor`（它把 float/24/32-bit 统一限幅转 16-bit），删除整个类，音效链恢复 `eq + surround`；保留 `setEnableAudioFloatOutput(true)` 让 32-bit float 原样交给音频输出，避开 media3 内部那条 float→16-bit 不 clamp 的转换（>0 dBFS 样本整数溢出 wrap 才是炸音主因）。均衡器与 3D 环绕只对 16-bit 激活，遇 24/32-bit/float 返回 NOT_SET 自动旁路，App 层**不再做任何位深转换、不限幅、不降电平**；96MiB 高码率缓冲保留防 underrun。② **网易云音质绝对正确，改回原样**：音质菜单项、切换 toast、播放器当前音质、下载弹窗档位名、下载文件名后缀，全部恢复 `nmLevelLabel` / `qualityLabel` 原路径，不受插入曲库探测影响；混合选中下载时不再用插入歌曲的规格覆盖网易云档位名，混合探测也不再把插入歌曲档位并进网易云的「N/M 首可用」。③ 插入音乐**不一定**准确：继续保留 Range 读文件头的实际规格探测（WAV/FLAC/MP3/Ogg/MP4），只在**整批全是插入歌曲**的下载弹窗、插入歌曲的音质菜单与当前音质里显示 `12.3 Mbps · 192000 Hz · 32-bit float PCM`；探测仍全静默、无入口、无提示
- 26.12.20：① 插入曲库继续**完全无感**（沿用 26.12.19：设置页零入口、零提示、静默刷新），本版新增的音质探测同样静默、不弹 toast、不加任何开关。② 音质**以实际直链为准**：新增 Range 读文件头探测，解析 WAV（含 IEEE float / WAVEFORMATEXTENSIBLE）、FLAC STREAMINFO、MP3 帧头、Ogg Opus/Vorbis、MP4 mvhd，得出真实码率 / 采样率 / 位深 / 是否浮点；60s TTL、索引刷新清缓存、切歌 / 打开音质菜单 / 打开下载弹窗时并发重探，结果写进 Compose state 自动重组。索引里 `audioQuality` 的「标准/无损/Hi-Res」静态标签不再作为展示，音质菜单显示 `12.3M · 192k/32f`、下载弹窗与文件名显示 `12.3 Mbps · 192000 Hz · 32-bit float PCM`，探测中显示「检测中…」、失败显示「实际音质未知」，不编造规格；下载文件名后缀也改用实际规格（内部档位键不变，不影响离线匹配）。③ 修超高码率炸音：新增 `PcmGuardAudioProcessor` 挂在音效链最前，允许解码器输出 float/24/32-bit int，统一**限幅（NaN/±Inf/>0dBFS 夹到 ±1）后转 16-bit 整型 PCM**，帧数/采样率/声道不变，AudioTrack 永远只收 16-bit；普通 16-bit 直接 bypass 零开销。`DefaultLoadControl` 固定 96MiB 目标缓冲并放宽到 20s/90s/5s/10s（旧配置按 1.5Mbps 初始带宽估计只给 11MB，12.3Mbps 源 60s 需 92MB，反复 underrun 造成断续爆音）
- 26.12.19：插入曲库改为**用户无感**。删除 26.12.18 设置页整个「插入曲库」分组（已插入数量 / 状态文字 / 可编辑地址输入框 / 刷新 / 清空按钮），删除 VM 里 `insertCount / insertMsg / insertAt / insertUrlText / onInsertUrlChange / clearInsertLib / clearNmPageCache` 与 `Prefs.insertLibUrl`；索引地址固定为代码常量 `InsertLib.DEFAULT_URL`。`refreshInsertLib` 收成 private 无参数方法：拉取失败 / 空索引 / 解析失败一律静默返回，**零 toast、零可见状态写入**；只在「索引为空或超过 6 小时」且联网时由 `autoInsertLib()` 静默触发。成功后只让 `aggregateCache / nmPageCache` 失效并重建 `songs`，**不清空当前屏幕上的搜索结果、不取消在途请求**（不再调 `clearSearchCache`），用户下次输入或回车自然带上新歌。用户可见文案全部中性化：下载弹窗档位说明、无 id 提示、下载失败原因、播放日志都不再出现「插入曲库」。歌曲进入搜索 / 专辑 / 歌手详情页、直链音质、下载单文件标签、TTML 逐字歌词等功能一行未动
- 26.12.18：新增「插入曲库」（无版权歌曲）。设置页新增分组：从 `https://cloud.iobit.de5.net/d/d3f17c4d2faae5d4c0f154baca43f075b/index.json` 拉取索引（地址可改/可清空/自动刷新），按示例解析 `id / songName / audioQuality / playLinks / albumId / artistId / level / lyrics_ttml`，兼容单对象/数组/包装对象/id-map、字符串或数字 id 与 level、playLinks 值为直链/数组/对象、ttml 内嵌或 URL。歌曲以 `ins_<id>` 进曲库并持久化原文：搜索（排最前且不受 localMatch 取 20 条截断）、按 albumId/artistId 合并进对应网易云专辑/歌手详情页（level 升序 0 最前、置顶去重、缓存命中同样合并）、点封面/歌手直达该 id 详情页，三处都展示。播放由 `gomusic://` resolver 从 playLinks 按档位取直链（缺档按完整档位序列向低档降，如 hires→exhigh），音质菜单只列真实档位、标签用 audioQuality 中文名；下载同样跳过网易云探测直接列档位，单文件 FLAC/ID3 内嵌元信息。`lyrics_ttml` 转 LRC + 逐字 YRC（span begin/end 生成字级时间轴，保留词间尾空格），离线只读本地索引不发请求。索引为空或超 6 小时启动/恢复联网时静默刷新，刷新后重建曲库并清搜索/详情页缓存（该设置页入口于 26.12.19 移除，改为完全静默插入）
- 26.12.17：① 歌手页「查看所有歌曲/专辑」入口与全量列表标题去掉全部数字，专辑分区标题「专辑 · N 张」改成「专辑」（全量列表「所有歌曲 · N 首 / 所有专辑 · N 张」→「所有歌曲 / 所有专辑」）。② 关注星标亮灭区分：以前实心/空心都用默认 `go.on` 同色几乎看不出，改成关注=主体色 #FA233B 实心、未关注=灰色空心。③ 播放器播放列表与歌词页顶部歌曲信息加跑马灯：`InfoHeader`（歌词页/队列页共用）、`QueueContent` 每行、`QueueSheet` 每行、`PlayerMoreSheet` 信息头、`LyricsSheet` 顶部小卡，统一改用带溢出检测的 `MarqueeText`（装得下静止、装不下无限滚动，避免直接挂 basicMarquee 时短文本偶发整行不绘制）；`MarqueeText` 同时补上全局字体（与 `Txt` 一致），换用后字号/字体不变
- 26.12.16：歌手页删掉顶部「概览/所有歌曲/所有专辑」切换按钮，改成概览原样 + 热歌区下方「查看所有 N 首歌曲 ›」、专辑区下方「查看所有 N 张专辑 ›」两个文字入口，进入独立全量列表（只有一行「‹ 返回」）；入口不再要求 `>20 首 / >10 张`（NM_PAGE_SIZE 正好 20，旧条件让用户根本看不到入口）。全量列表用 `rememberLazyListState + derivedStateOf` 监听触底，歌曲调 `loadMoreNmPage(0)`、专辑调 `loadMoreNmPage(1)` 继续请求下一页，底部显示加载中/已到底，配合 `hasMore / loadingMore / canPage` 守卫；本地歌手页本就全量不触发。修「第二次打开歌手页无法加载图片」：详情页缓存从 `Pair<songs,albums>` 改成 `NmPageSnapshot(songs,albums,cover,subtitle)`，从歌手页点进专辑再返回时 `openNmGroup` 命中缓存会把真实头像/歌手名一并恢复（旧逻辑缓存命中直接 return，`nmPageCover` 停留在 null），快照没带封面时后台补一次 artistDetail 并写回；翻页结果也写回缓存，第二次打开不回第一页；封面再加「歌曲封面」最终兜底
- 26.12.15：① 平板搜索框输入法闪退——`SearchPage` 用 `BoxWithConstraints` 的 `maxWidth > maxHeight*1.15` 判横屏，`adjustResize` 下 IME 弹出缩小 maxHeight 导致 land 翻转，header 在双栏/单栏间迁移使 BasicTextField 销毁重建、IME 收到变化的 EditorInfo 崩溃；改用 `LocalConfiguration`（orientation / screenWidthDp / screenHeightDp）判定，键盘弹出不改配置。② 搜索歌单无结果——`searchAllStream` 回调与 `enrichSearchCovers` 用 3 参 `Aggregate(...)` 重建，把已返回的 playlists 抹成空；改为始终带 `cur.playlists`（含缓存命中补查路径）。③ 歌手/专辑页：`albumArtist` 并入首屏第一波并发（原来等 bundle 回来才另起一轮），歌曲/详情/专辑/简介/关注/相似歌手同一波发出，首屏加载时显示 CircularProgressIndicator。④ 歌手页新增「概览 / 所有歌曲 / 所有专辑」三视图，删除重复「专辑」LazyRow，专辑区「查看全部」进两列全量网格、点每张进专辑详情，热门歌曲「查看所有 N 首」进全量列表。⑤ 歌单强同步：`onStart` → `onAppForeground()` 每次进入/回前台跑 `syncNmPlaylists(force=true)`（30s 节流），云端没有的本地新建上传、本地没有的云端下载、两边都有取并集补传并写回本地；本地任何改动（封面/顺序/加歌/删歌/删除/重命名/还原字符导入/资料库新建/新建歌单）一律以本地为准，新增 `reconcilePlaylistToCloud` 做 add/del/order 全量对账（云端拉取失败只 add 不误删），导入与资料库新建也 `uploadLocalPlaylist`；只有「资料库 dev: 且查不到在线 id」的歌不参与，`Song.nmId`/`localMeta.nmId` 补到 id 的仍可上传；「我喜欢的歌曲」维持红心增量同步 + 强同步合并、pendingUnlike 重放
- 26.12.14：补回「歌词滚动层次感」——26.12.13 把整体滚动改成一次 retarget 到总位移，逐句 50ms 节奏只剩行波纹，行波纹又是位移瞬移 + 几乎临界阻尼的单调回落，8 行叠在一起。现在总位移按可见行拆成 n 份（当前句权重最大），每 50ms `retarget(target + share)` 推一份，弹簧 position/velocity 全程保留，速度曲线出现「渐强→主推→渐弱」的一波；份额放完前 `allowSettle=false`，不在两份之间停一下再起步，长帧一帧补多份不丢句。行波纹改**速度冲量**（从 0 连续上抬、不再瞬移），补偿系数 2.45 使峰值到位，每行 duration/bounce 按 j 渐变得软慢弹，波峰按 0.067→0.45s 拉开；depth 从「旧句 0.55~1.0、未来句 0.30/0.15/0.15」改成「0.24~0.85、当前句 1.0、0.52/0.34/0.16」，每行幅度都不同；幅度 20→24dp。高亮淡化改用基于本轮起点/总位移的 `scrollProgress`，target 逐份前移不再跳。全部仍是弹簧，无 ease-out / cubic-bezier / 固定时长曲线
- 26.12.13：歌词滚动换成**可中断阻尼弹簧**（新增 `Spring.kt`）——`x'' + 2ζωx' + ω²(x−target)=0`，`duration=0.5s → ω=2π/duration`、`bounce=0.16 → ζ=1−bounce`；半隐式欧拉逐帧积分，`dt>1/240s` 拆子步；`retarget` 只改目标、保留 position/velocity，不归零、不重启固定时长缓动；位置与速度双阈值都够近才停，解决急停与掉帧抖动。删除 26.12.4~26.12.11 全部固定时长曲线（分段 easeInOutCubic / smootherstep / 钟形包络 / 整体渐隐 / 尾段滑行）。用户拖动由用户直接控制 position 并按列表位移估算 velocity，松手保留释放状态；无自动目标时用 `glide()` 无回弹摩擦惯性慢停；逐句 +50ms 保留为「每行按 j×50ms 获得位移冲量，再各自弹簧回落」，一句不漏。另修：前奏期间切进歌词页第一句「瞬间高亮后灭」（初值改用播放器真实位置且 controller 未连按 0）；行距新增自动（随字号 18→30dp 等比放大）/手动（8~40dp）设置，`spacedBy` 不再写死 18dp
- 26.12.12：修「本地音乐没有罗马音也没有逐字滚动」——下载/meta/容器标签此前只存 yrc+lrc，`/lyric/new` 的 ytlrc/yromalrc/tlyric/romalrc 四轨在下载那刻就丢；设备本地分支又只在「本地 LRC 为空」时在线补词且只取 lrc 文本，于是 `hasWordTiming=false`、`hasRoman=false`。新增 `LyricRaw` 六轨模型与 `Netease.lyricRawAll`；`DownloadMeta`/`TagInfo` 增四轨，FLAC Vorbis Comment 与 ID3v2 TXXX 同步写入读回（`GOMUSIC_META` 亦含）；下载写 meta 收齐六轨；`tagLyrics` 六层兜底收齐六轨构造 WordLyric（无 yrc 时退行级但照样贴罗马音/译文）；设备本地音频有 nmId 就在线取完整六轨并落 `localMeta`，之后离线/无网也有逐字与罗马音；旧下载文件在线播一次自动补 `localMeta`；在线/离线/兜底分支统一优先带逐字或罗马音的 WordLyric。渲染层未改（`hasWordTiming` 管逐字扫光与每帧刷新，`line.roman` 非空即显示）
- 26.12.11：「每一句依次 +50ms，每一句都要」——26.12.7 为了「当前句最后滚到位」把滚动段数砍成 rank+1、行波纹只覆盖 j=0..rank+2，且跳过制作信息行与间奏三点行，导致当前句之后的可见句完全不动。现在行波纹只要 j>=0 就按 j×50ms 错峰（无上界、不跳过 meta/间奏），列表整体滚动段数 = 本轮全部可见行数，第 k 段与第 k 句同相位，每一句都有自己的那一段；CASCADE_MAX_SEG 8→12 保证正常可见行不被截断。当前句仍是幅度焦点，但不再「最后一句才启动」。26.12.8 的 smootherstep 尾段滑行 / 最后一段同曲线 / cascadeFade 整体渐隐 / 钟形包络 / 连续高亮淡化全部保留
- 26.12.10：修「本地音乐歌词解析错误」——容器标签里的 YRC 制作信息 JSON（`{"t":0,"c":[{"tx":"作词: "}…]}`）被当作无时间轴纯文本歌词补时间轴，整段 JSON 以大字铺满歌词页。新增 `LyricNormalize`：整体 JSON 可解析性判定 → yrc 原文逐行解析 → `/lyric/new` 响应 / `GOMUSIC_META` 字段抽取 → 制作信息识别（meta 静态展示、不进滚动歌词）→ 识别不出的 JSON 一律丢弃；`parseYrc` 支持整体 JSON 数组与 `c` 纯字符串元素。全链路接线：TagLyrics 候选、LocalAudio 缓存与同名 .lrc（坏缓存自动删）、tagLyrics 多层兜底、ensureTimed、installWordLyric、onItem 四个分支、lyricLines/parseLrc、在线 `/lyric` 与 `/lyric/new`、下载写 meta 前、历史译文缓存。设备本地歌曲只有制作信息时归一化为空，自动触发原有在线补词
- 26.12.9：①新增可管理的下载任务队列（下载任务/已下载双标签，逐条进度、取消、重试、移除、取消全部、清空已结束）；②修下载音质探测——旧探测客户端/参数/level 判定与实际下载口径不一致，且失败时悄悄退回常用 5 档，现复用同一 tryLevel 四态（可用/明确没有/未探出/风控），弹窗只列确认可用档位并标 N/M 首，支持重新查询与主动按常用档位下载；③资料库改为文件缓存：启动读缓存即显示 + 全量扫描一次并写缓存，运行期间不再自动获取（去掉 MediaStore 监听），仅手动刷新重扫、下载完成/导入插入单曲；④资料库长按可「移出资料库 / 删除本地文件」，隐藏集合持久化，重扫不再出现；⑤按钮压缩为分段小条 + 单行横滑 30dp 工具条
- 26.12.8：只修「歌词滚动停止阶段太生硬激烈」——26.12.7 收尾是 easeInOutCubic 最后一段 240ms 急刹（二阶导突变）+ 主阶段 p 到 1 整屏猛停 + 末尾 `scrollBy(total-applied)` 一次性补齐并硬切相位。改：主阶段只推进 93% 位移，最后 7% 交给 300ms **smootherstep**（一阶/二阶导两端都为 0）绵长滑行到位；最后一段（当前句）缓动同样换 smootherstep；新增整体渐隐包络 `cascadeFade`，行波纹在滑行窗口里随列表同步从 1 平滑降到 0，不再各自硬归零；去掉一次性补齐与相位硬切。逐句 50ms 接力、20dp 幅度、钟形包络、连续高亮淡化、逐字时间轴全部保留
- 26.12.7：①应用外更新改走系统浏览器（ACTION_VIEW + 选择器），不再进应用内 WebView 被强制 UA/cookie 挡掉；②专辑/歌手长按大图与简介页保存统一走 `bestCoverBytes`——按 1000/1500/2000/3000 档逐个带 UA/Referer 取图并 `inJustDecodeBounds` 解码校验真实尺寸，短边 ≥1000 才落盘，不再把 picUrl 的 300×300 缩略图当成功；③歌词接力改为「旧句先滚、当前句最后滚」——记录本轮最上方可见行 `first` 与当前句序号 `rank`，每行按 `j=i-first` 错峰 50ms、当前句 `j=rank` 最后启动，列表整体 scrollBy 用同一组 0..rank 段推进，幅度旧句由小到大/当前句最大/未来 2 行余韵，滚动与波纹同相位不再打架
- 26.12.6：①歌词层次找回——26.12.5 所有行同幅度 8dp、波峰 420ms 把逐句 50ms 接力抹成匀速直线，改波纹幅度 20dp 且按与当前句距离纵深衰减（近大远小）、单句波纹/单段滚动 420→240ms、钟形包络收窄到 0.40，连续 scrollBy / 钟形包络 / 波纹自然收尾 / 高亮交叉淡化 / 逐字时间轴全部保留；②应用内更新下载提速——弃「加速→直连」串行单连接，改所有候选并发 1 字节 Range 探测竞速、总大小切 3~6 块并发下载且块轮流走不同源、块级失败换源重试、`.part`+`.idx` 断点续传、256KB buffer 与 100ms 进度节流，服务端不支持 Range 时退回单连接并续传
- 26.12.5：在 26.12.4 的逐帧连续接力滚动之上磨掉最后三处硬感——每行上抬由半正弦改钟形 smoothstep 包络（值与导数两端都为 0，不再硬起硬停）、相位一直推进到最后一行波纹自然归零才收尾（不再把仍在上抬的行硬拽回 0）、行级高亮随滚动进度做旧句淡出 / 新句淡入的连续交叉过渡（不再滚完亮度一刀切）；逐句 50ms 接力、连续 scrollBy、逐字时间轴全部保留
- 26.12.4：修「歌词动画生硬、没有滚动感」——26.12.3 是 scrollToItem 瞬间跳 + 每行从 +48dp 用 260ms tween 硬弹回，列表本身没有连续位移。改回**逐帧 scrollBy 连续滚动**：总位移拆成 n 段（可视行数 3~6），第 k 段在 k×50ms 启动、easeInOutCubic 平滑推进，每 50ms 一句接力，列表全程连续移动且速度带层次；每行再按同一相位叠加错峰 50ms 的半正弦轻微上抬（8dp，起止为 0、全程连续无跳变），取代原来的硬弹；总时长约 570~670ms，高亮节奏与逐字时间轴不变
- 26.12.3：把「滚动延迟」彻底澄清为**逐句级联上滚**——切句后当前句先上滚，隔 50ms 下一句上滚，再隔 50ms 第三句上滚……一行行错峰形成层次；撤掉 26.12.2 那种「整列表等 180ms 再一次性滚」的做法，也撤掉旧的整列表平滑滚动与果冻回弹；只保留每行纵向位移，无旋转/缩放/左右摇摆，高亮节奏与逐字时间轴不变
- 26.12.2：歌词「延迟」纠正为滚动动画延迟（切句后统一等 180ms 再启动 420ms 滚动，高亮恢复即时/滚完才亮，撤销 26.11.101 起误加的高亮 50% 转移与逐句脉冲）；资料库补四路扫描（MediaStore + 已下载 + 手动导入 + 公共目录递归找音频）与系统文件选择器导入、按钮改分段控件 + 卡片式操作；设置页背景与标题栏同色；专辑/歌手页重做点击逻辑（点封面看大图、长按保存、更多看简介）、简介弹窗改可滑动卡片、修复封面串页、长按保存支持本地图与 IO 线程、关注改 /artist/sub 兜底 /follow + 乐观更新 + 按名字补 id、热门歌曲 20 首可展开、歌手页请求并行并缓存
- 26.12.1（12 月正式版）：在 26.11.102 工作提交基础上正式发布——新版逐字歌词与老版一样在切句动画 50% 转移高亮、逐句递增 100ms 流动；切句左右扭动/缩放形变彻底删除；继续补清设置页、社交、搜索、投屏、均衡器、电台、录制等页面残留的说明/引导/空状态提示；版本号按月份改为 26.12.1
- 26.11.102：新版逐字歌词也套用老版的「延迟转移 + 逐句流动」效果（两种歌词统一在切句动画 50% 转移高亮、向后逐句递增 100ms 脉冲；字级时间轴仍严格线性）；删掉切句时当前行的左右扭动 / 缩放形变；全项目清除界面上残留的说明 / 引导 / 提示小字（设置页、均衡器、简介页、登录、录制、投屏、更新、搜索、社交、资料库等），输入框占位提示置空，副标题只保留数据，按钮 / 标题 / 加载状态 / 空状态 / 动态反馈保留
- 26.11.101 大改版：资料库取代电台页（全盘扫描本地音频 + 已下载歌曲，读文件内置元信息，按歌手/专辑分组、未知兜底、搜索、批量加入歌单/播放列表/新建歌单，启动与媒体库变化实时刷新，这部分歌曲不上传云端）；专辑页 / 歌手页按 Apple Music 样式重做（大图长按保存最清晰封面、简介弹窗、星标关注与相似歌手）、首页新增「关注歌手新歌」板块、首页卡片放大到 126dp；私信资源改成图片+文字卡片且支持打开分享的歌手；去除全部网易云脚标与无效引导文字；默认主体色 #FA233B；删除简繁转换，新增英语/简体中文/繁體中文/Français/Русский/Español/العربية 实时语言切换（默认跟随设备，阿拉伯语 RTL）；设置页改 iOS 分组风格；老版歌词高亮在切句动画 50% 时转移，并向后逐句递增 100ms 形成流动感（新版逐字动画不变）
- 搜索缓存（26.11.100）：结果缓存 TTL 缩到 2 分钟且键里带「曲库指纹」，下载 / 删除 / 导入 / 同步歌单后旧结果自动失效；命中缓存也重算本机曲库，新歌不会被挡。搜索页标题栏有「刷新」按钮可强制不走缓存重搜，设置里另有「清除搜索缓存」，与磁盘「清除缓存」联动，网络恢复也会自动清并重新搜索
- 下载过程显示实时速度与进度（页面顶部进度条 + 通知栏），逐首顺序下载
- 已下载的歌曲不会重复下载；需要重下时在「设置 → 已下载」里点该行的重新下载
- 离线（26.11.97/98/99）：系统网络回调自动按真实联网状态进入 / 退出；没网时首页只列全部已下载歌曲、歌单页照常显示所有歌单，其余页面点「刷新」重新检测网络；已下载歌曲本地播放不发任何网络请求，歌词按「音频内嵌标签 → 下载索引内联 meta → 旧 sidecar → 容器头尾通用标签」多层兜底，标题 / 歌手 / 专辑 / 封面同源
- 后台播放 + 通知栏/锁屏控制（MediaSessionService）

## 列表流畅度
- 长列表给每项加 `key` / `contentType`，滑动时复用已有组合
- 已下载判断改成 HashSet 查询，不再逐首线性扫描
- 歌曲索引表只随歌曲列表重建一次，不再每个列表项重建
- 正文文本去掉等宽数字字体特性（仅时间保留），减少文本排版开销
- 播放进度只在播放页/歌词页可见时刷新，浏览列表时不再每秒写状态触发重组
- 歌单页 / 播放队列改用惰性列表（原来一次性组合全部行），进入更快
- 歌曲排行、专辑/歌手分组结果缓存，搜索只做过滤；退出二级页不再重新洗牌
- 进入二级页时不再组合主页长列表
- 图片加载保持原始策略：封面直接交给 Coil。若服务端返回的是 `data:` 内嵌 base64 封面，
  Coil 不会进内存缓存、每次都要重新解码，**这是滑动卡顿的主要来源**；
  建议接口返回 http 封面地址（或缩略图地址），列表会明显变顺。

## 网络稳定性
- 启动时不再探测任何曲库源站，直接由本地持久化数据组装曲库
- 网易云接口（搜索 / 歌词 / 取地址）失败自动重试，超时走本地兜底
- DNS 优先解析 IPv4，规避部分 WiFi 下 IPv6 不通导致的 `Software caused connection abort`
- 请求带 `Connection: close`，避免连接复用被中途断开
- 连接超时 20s / 读取 40s，比原来更宽松

## 未实现 / 已知限制
- 旧曲库源站的管理页 `/dev`、上传转码与多段音频解析均已随源站一起移除。
- 旧曲库源站（`/api/songs`、`/api/song/:id` 等）已彻底移除；在线曲库只接网易云，其余是设备本地文件 / 已下载文件 / 还原字符导入的歌单。

## 构建 APK
**方式一：Android Studio**  打开本目录 → 等 Gradle 同步 → Build > Build APK(s)。

**方式二：命令行**（需 JDK 17 + Android SDK，设置 `ANDROID_HOME`）
```
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

**方式三：GitHub Actions**  推到 main 后自动构建。正式版 APK 会发布到仓库右侧 **Releases**（tag `v1.1.0`），
签名用的是固定 keystore；Actions 页的 “Build APK” / “Build Release APK” 也各有一份 Artifacts 可下载。
