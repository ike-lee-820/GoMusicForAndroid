# GoMusic 26.12.23

三件事：**详情页退出层级**、**插入曲库按真实 id 与优先级插入**、**继续根治炸音**。versionCode 227 / versionName `26.12.23`。插入曲库仍完全无感（零入口、零提示、静默刷新）。

## ① 歌手页 / 专辑详情页退出不合理

`AppleArtistBody` 里「查看所有歌曲 / 查看所有专辑」的 `fullView` 原先是页面内部的 `remember` 状态，两个后果：

- 处于全量列表时按系统返回，根层 `BackHandler` 直接把整个歌手页 pop 掉 —— 明明只是想退回概览；
- 从「所有专辑」点进某张专辑详情再返回，局部状态已丢失，只回到**歌手页概览**，也就是你看到的「在专辑详情内退出却退到了歌手页」。

现在：

- `fullView` 提升到 `MainViewModel`，按 `kind/id` 存在 `nmPageFullView: Map<String, Int>`，每个详情页各记各的；
- `TopBar` 返回按钮与根层系统返回统一走 `popPage()`：**当前页停在「所有歌曲/专辑」时先退回概览**，再按一次才 pop 页面；全量列表内部另注册一条更高优先级的 `BackHandler` 保证这点；
- `openNmGroup` 打开新详情页时只重置**这一页**的视图、不动其它页，且同 `kind/id` 不再重复压栈。所以从「所有专辑」→ 专辑详情 → 返回，会回到原来的「所有专辑」列表而不是概览。

## ② 插入曲库：先查全信息，再按优先级插入

之前只在 json 给了合法 `albumId`/`artistId` 时按 id 补名字，而示例里的 `"000"` 解析成 0，`forAlbum(0)` / `forArtist(0)` 直接返回空 —— 详情页自然「没有插入」；搜索也只匹配 songName，搜歌手/专辑名搜不到。

现在拿到 index.json 后，对**每一首**插入歌曲做在线补全：

- 用 `songName`（+ 已有歌手名）走 `/cloudsearch` 单曲搜索，取最匹配的在线歌曲，读出 **albumId、artistId、专辑名、歌手名、标准歌名、封面**；
- 结果以 `s<id>` 键写进 `insertLibNames` 持久化，`load()` 在重启 / 离线时自动还原；同时补 `a<albumId>` / `r<artistId>` / `c<albumId>` 键；
- `"000"`、空字符串、缺失的 id 一律用查到的真实 id 覆盖；`artistName` / `albumName` / `cover` 同样按在线结果补齐；
- 分批 6 首并发，已查过的不再请求，全程静默，查询失败只影响那一首的元数据、不影响歌曲进曲库。

插入时机与顺序：

- **搜索**：插入歌曲按 `level` 升序（0 最前）置于结果**最前**，且不受本机结果取 20 条截断；搜歌名、歌手名、专辑名、在线查到的标准名都能命中；
- **专辑详情页 / 歌手详情页**：首次加载与缓存命中都执行 `InsertLib.merge(kind, id, base)`，按真实 id 匹配、按 level 升序接在原有曲目前、置顶去重；缓存里仍只存网易云原始曲目，翻页 offset 不受影响。

## ③ 炸音：这次把数据链路也一起查了

前面几版都在音频输出链上打转，这版补上三个更靠前的根因，且**仍然严格不降幅、不降位深**：

1. **直链不再强升 https**。`playLinks` 可能给只支持 `http://` 的自建 / CDN 源，resolver 以前无条件改成 `https://`，拿到 403 / 证书错误页 / HTML 后被 ExoPlayer 当音频解，就是持续爆裂的「炸音」。现在**原样使用**（Manifest 早已开启 `usesCleartextTraffic`），探测用的也是同一地址。
2. **确定性关闭 offload 与 AudioTrack 重采样**。`DefaultAudioSink.Builder` 上反射 `setEnableAudioOffload(false)`；`disableAudioOffload` 改用 `declaredClasses` 找 `Builder`（原来拼 `$Builder` 字符串可能找不到）；`setEnableAudioTrackPlaybackParams(false)` 让倍速 / 变调交给 media3 的 PCM 处理器，不让设备 DSP 在 192 kHz float 链上重采样。
3. **本地大文件不进 SimpleCache**。资料库现在能扫出几百 MB 的 192 kHz / 32-bit float WAV，`CacheDataSource` 边读边往缓存写，seek 或缓存空间不足时数据容易错位。新增 `LocalDirectDataSourceFactory`：`file://` / `content://` 直接读上游，网络直链仍走原缓存，离线播放能力不变。
4. **采样率钳到设备支持的值**。`PcmDirectAudioProcessor` 读 `AudioTrack.getNativeOutputSampleRate()`，输入采样率超过设备原生值时按整数倍抽帧（每组取第一帧，**不做平均、不做缩放、不对样本做任何运算**），输出采样率同步除以同一倍数 —— 时长、音调、位深、电平、每个有效样本的数值全部不变；普通 44.1/48 kHz 的 `ratio=1`，链路零变化。192000 Hz → 48000 Hz（4×）后 AudioTrack 不再被要求播它不支持的规格，这是「依旧严重炸音」最可能的设备侧根因。超过 0 dBFS 的浮点样本仍原样保留，只把 NaN/±Inf 这类非音频样本置 0。
5. 96 MiB 高码率缓冲、显式 `setEnableFloatOutput(true)`、链首透明直通全部保留。

## 说明与取舍

- 你附的文档解析服务仍报「请求失败」，沙盒直连 `index.json` 返回 **403**，本地 Gradle 分发同样 403 —— 本次**未读取真实索引、未做实机联网 / 画面 / 听感验收**，以 CI 编译＋签名校验为准。在线补全依赖该网易云接口可用且能按歌名搜到；搜不到的歌仍按 json 原值进曲库，只是不能按专辑/歌手详情页插入。
- 采样率钳制只改采样率，不改位深、不改幅度、不改声道、不改样本值；抽帧是整数倍取帧而非重采样滤波，超高频会有轻微混叠，但相比「完全播不了 / 爆裂」是可用的折中。若设备原生采样率查询返回异常按 48 kHz 兜底。
- 歌曲 / 专辑 / 歌手名等资料信息仍不翻译；网易云音质标签继续按原样显示；26.12.22 及更早改动全部保留。

等效验证 5 组：返回栈状态机（所有专辑 → 专辑详情 → 返回恢复列表 → 再返回回概览 → 再返回退出）、逐首在线补全把 `"000"` 换成真实 id 并按 level 合并 / 四种关键词命中、直链与 offload / PlaybackParams / 本地缓存旁路 / 采样率抽帧时长与样本值不变、无感与早期改动未动、8 个文件括号平衡。
