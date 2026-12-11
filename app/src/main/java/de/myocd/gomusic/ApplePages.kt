@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package de.myocd.gomusic

import android.graphics.BitmapFactory
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 26.11.101：专辑 / 歌手页按 Apple Music 参考图重做。
 *
 * - 专辑页（图一）：大封面、标题、红色歌手名、简介两行 +「更多」弹窗、
 *   带序号曲目、底部统计；原 ActionRow 的全部功能收进右上角 ⋮。
 * - 歌手页（图二）：大幅头像 + 渐变遮罩、星标关注、Top Songs / 精选专辑 /
 *   专辑 / 相似歌手等分区，所有按钮同样收进 ⋮。
 * - 两页大图都支持长按下载最清晰版本（去掉缩略参数后取原图存到下载目录）。
 */
@Composable
fun AppleAlbumPage(vm: MainViewModel, s: Screen.Album) {
    val ctx = LocalContext.current
    val list = remember(vm.songs, vm.snapshots, vm.queueSongs, s) {
        vm.songsForGroup(s.artist, s.album)
    }
    // 26.12.2：封面用专辑分组自己的图，简介只认本专辑，避免串到上一页
    val cover = vm.albumGroupList.firstOrNull { it.title == s.album }?.cover
        ?: list.firstNotNullOfOrNull { it.coverUrl }
    val intro = vm.intro?.takeIf { it.kind == "album" && it.title == s.album }?.desc.orEmpty()
    AppleAlbumBody(
        vm = vm,
        title = s.album.ifBlank { "未知专辑" },
        artist = s.artist,
        cover = cover,
        songs = list,
        intro = intro,
        onArtist = { vm.stack.add(Screen.Artist(s.artist)) },
        onIntroPage = { vm.openLocalAlbumIntro(s.artist, s.album, cover, list) },
        menuExtra = { dismiss ->
            AppleMenuItem("分享") { dismiss(); shareText(ctx, "${s.album} ${vm.albumLink(s.artist, s.album)}") }
            AppleMenuItem("私聊分享") {
                dismiss()
                val aid = list.firstOrNull { it.nmAlbumId > 0 }?.nmAlbumId ?: 0L
                if (aid > 0) vm.beginShare(MainViewModel.ShareItem("album", aid, s.album, cover))
                else vm.toast("当前歌曲不是网易云歌曲，无法发送音乐私信")
            }
        },
    )
}

@Composable
fun AppleArtistPage(vm: MainViewModel, s: Screen.Artist) {
    val list = remember(vm.songs, vm.snapshots, vm.queueSongs, s) { vm.songsForGroup(s.name) }
    val albums = remember(list) { vm.albums(list) }
    val info = vm.artistInfo[s.name]
    val img = info?.image?.takeIf { it.isNotBlank() }
        ?: list.firstOrNull { it.artist.contains(s.name, true) }?.coverUrl
        ?: list.firstNotNullOfOrNull { it.coverUrl }
    val artistId = list.firstNotNullOfOrNull { it.nmArtistId.takeIf { v -> v > 0 } } ?: 0L
    LaunchedEffect(artistId) { if (artistId > 0) vm.loadArtistSocial(artistId) }
    AppleArtistBody(
        vm = vm, name = s.name, cover = img, songs = list, albums = albums,
        intro = info?.bio.orEmpty(), artistId = artistId,
        onAlbum = { g -> vm.stack.add(Screen.Album(g.artist, g.album)) },
        onArtistDetail = { vm.openLocalArtistIntro(s.name, img, list) },
        onSimilar = { b -> vm.openNmGroup(Group(b.name, "", b.cover, emptyList(),
            source = SRC_NETEASE, nmId = b.id, nmKind = "artist")) },
    )
}

/** 网易云专辑 / 歌手详情页同样套用参考图 */
@Composable
fun AppleNmDetailPage(vm: MainViewModel, s: Screen.NmSongs) {
    val go = LocalGo.current
    LaunchedEffect(s.kind, s.id) {
        vm.ensureNmPage(s)
        if (s.kind == "artist") {
            // 26.12.2：简介 / 关注 / 相似歌手一次并行拉取并缓存，取代两个串行入口
            vm.loadArtistPage(s.id, s.title, s.cover)
        } else if (s.kind == "album") {
            vm.loadIntro(Screen.AlbumIntro(s.id, s.title, s.cover, s.artist))
        }
    }
    val songs = vm.nmPageSongs
    // 26.12.2：只认属于当前 id 的封面，避免上一页的图串到新页面。
    // 26.12.16：缓存命中会恢复真实头像；万一仍为空，再退搜索卡封面，
    // 最后用已加载歌曲的封面兜底 —— 第二次打开不再出现整块灰图。
    val cover = (vm.nmPageCover.takeIf { vm.nmPageCoverFor == s.id }
        ?: s.cover
        ?: songs.firstNotNullOfOrNull { it.coverUrl })
    // 26.12.15：首屏歌曲还没回来时给一个明确的加载动画，不再白屏干等。
    // 歌曲 / 详情 / 专辑 / 简介 / 关注 / 相似歌手已由同一波协程并发发出。
    if ((s.kind == "artist" || s.kind == "album") &&
        vm.nmPageLoading && songs.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = go.primary)
        }
        return
    }
    if (s.kind != "artist" && s.kind != "album") {
        // 歌单页不在本次改版范围内，保留原来的列表样式
        NmSongsPage(vm, s)
        return
    }
    if (s.kind == "artist") {
        AppleArtistBody(
            vm = vm, name = s.title, cover = cover, songs = songs,
            albums = vm.nmPageAlbums,
            intro = vm.intro?.takeIf { it.kind == "artist" && it.id == s.id }?.desc.orEmpty(),
            artistId = s.id,
            onAlbum = { g -> vm.openNmGroup(g) },
            onArtistDetail = { vm.openArtistIntro(s.id, s.title, cover) },
            onSimilar = { b -> vm.openNmGroup(Group(b.name, "", b.cover, emptyList(),
                source = SRC_NETEASE, nmId = b.id, nmKind = "artist")) },
        )
    } else {
        AppleAlbumBody(
            vm = vm, title = s.title, artist = vm.nmPageSubtitle, cover = cover,
            songs = songs,
            intro = vm.intro?.takeIf { it.kind == "album" && it.id == s.id }?.desc.orEmpty(),
            onArtist = {
                val an = vm.nmPageSubtitle
                // 26.12.2：按歌手名匹配 id，别随手抓到合唱里别的歌手
                val aid = songs.firstNotNullOfOrNull {
                    it.nmArtistId.takeIf { v -> v > 0 && it.artist.contains(an, true) }
                } ?: songs.firstNotNullOfOrNull {
                    it.nmArtistId.takeIf { v -> v > 0 }
                } ?: 0L
                if (aid > 0) vm.openNmGroup(
                    Group(an, "", cover, emptyList(), source = SRC_NETEASE,
                        nmId = aid, nmKind = "artist")
                ) else if (an.isNotBlank()) vm.stack.add(Screen.Artist(an))
            },
            onIntroPage = { vm.openAlbumIntro(s.id, s.title, cover, vm.nmPageSubtitle) },
            menuExtra = { dismiss ->
                AppleMenuItem("私聊分享") {
                    dismiss(); vm.beginShare(MainViewModel.ShareItem("album", s.id, s.title, cover))
                }
                AppleMenuItem("新建歌单并添加") { dismiss(); vm.createFromNmPage(s.title, cover) }
            },
        )
    }
}

// ---------------------------------------------------------------- 专辑页（图一）

@Composable
private fun AppleAlbumBody(
    vm: MainViewModel,
    title: String,
    artist: String,
    cover: String?,
    songs: List<Song>,
    intro: String,
    onArtist: () -> Unit,
    onIntroPage: () -> Unit,
    menuExtra: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val go = LocalGo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var showIntro by remember { mutableStateOf(false) }
    // 26.12.2：点封面 = 看大图，长按 = 保存，简介只走「更多 / 菜单」
    var showCover by remember { mutableStateOf(false) }
    val w = minOf(LocalConfiguration.current.screenWidthDp * 0.74f, 320f).dp

    Column(Modifier.fillMaxSize()) {
        TopBar(vm, trailing = {
            Box {
                IconBtn(Icons.Outlined.MoreVert, "更多") { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    val dismiss = { menu = false }
                    AppleMenuItem("播放") { dismiss(); if (songs.isNotEmpty()) vm.playSongs(songs, 0) }
                    AppleMenuItem("随机播放") { dismiss(); if (songs.isNotEmpty()) vm.playSongs(songs.shuffled(), 0) }
                    AppleMenuItem("下载") { dismiss(); vm.download(songs) }
                    AppleMenuItem("加入播放列表") { dismiss(); songs.forEach { vm.addToQueue(it) } }
                    AppleMenuItem("添加至歌单") { dismiss(); vm.pick(songs.map { it.ssid }, title, cover) }
                    AppleMenuItem("简介") { dismiss(); showIntro = true }
                    menuExtra(dismiss)
                }
            }
        })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Cover(
                        cover,
                        Modifier.size(w).aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = { showCover = true },
                                onLongClick = {
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            saveHdCover(ctx, cover, title)
                                        }
                                        vm.toast(if (ok) "已保存高清封面" else "没有可用的封面原图")
                                    }
                                },
                            ),
                        12.dp, hd = true,
                    )
                    Spacer(Modifier.height(18.dp))
                    Txt(title, 22, weight = FontWeight.Bold, align = TextAlign.Center)
                    Spacer(Modifier.height(4.dp))
                    Txt(
                        artist.ifBlank { "未知歌手" }, 18, color = go.primary,
                        modifier = Modifier.clickable(onClick = onArtist).padding(8.dp),
                        align = TextAlign.Center,
                    )
                    if (intro.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth()) {
                            Txt(intro, 13, color = go.muted, maxLines = 2,
                                modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Txt("更多", 13, color = go.primary, weight = FontWeight.Bold,
                                modifier = Modifier.clickable { showIntro = true })
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GoButton("播放", icon = Icons.Outlined.PlayArrow, primary = true) {
                            if (songs.isNotEmpty()) vm.playSongs(songs, 0)
                        }
                        GoButton("随机播放", icon = Icons.Outlined.Shuffle) {
                            if (songs.isNotEmpty()) vm.playSongs(songs.shuffled(), 0)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
            // 26.12.49：key 带位置，任何来源的重复 ssid 都不会让 Compose 抛
            // 「Key 已使用」（插入歌自身重复的根因已在 InsertLib 修掉，这里是兜底）
            itemsIndexed(songs, key = { i, s -> "$i#${s.ssid}" }) { i, song ->
                AppleNumberedSong(vm, i + 1, song, songs)
            }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                    Txt("${songs.size} 首歌曲", 13, color = go.muted)
                }
            }
        }
    }
    if (showIntro) {
        IntroDialog(title, intro.ifBlank { "暂无简介" }, onIntroPage) { showIntro = false }
    }
    if (showCover) {
        CoverViewer(cover, title, vm) { showCover = false }
    }
}

@Composable
private fun AppleNumberedSong(vm: MainViewModel, no: Int, song: Song, all: List<Song>) {
    val go = LocalGo.current
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { vm.playSongs(all, all.indexOf(song).coerceAtLeast(0)) }
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(no.toString(), 15, color = go.muted, modifier = Modifier.width(28.dp))
        Column(Modifier.weight(1f)) {
            Txt(song.title, 16, maxLines = 1)
            if (song.artist.isNotBlank()) Txt(song.artist, 12, color = go.muted, maxLines = 1)
        }
        Box {
            IconBtn(Icons.Outlined.MoreVert, "更多", size = 30.dp) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                AppleMenuItem("下载") { menu = false; vm.download(listOf(song)) }
                AppleMenuItem("加入播放列表") { menu = false; vm.addToQueue(song) }
                AppleMenuItem("加入歌单") {
                    menu = false; vm.pick(listOf(song.ssid), song.title, song.coverUrl)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 歌手页（图二）

@Composable
private fun AppleArtistBody(
    vm: MainViewModel,
    name: String,
    cover: String?,
    songs: List<Song>,
    albums: List<Group>,
    intro: String,
    artistId: Long,
    onAlbum: (Group) -> Unit,
    onArtistDetail: () -> Unit,
    onSimilar: (ArtistSocial.ArtistBrief) -> Unit,
) {
    val go = LocalGo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var showIntro by remember { mutableStateOf(false) }
    var showCover by remember { mutableStateOf(false) }
    // 26.12.23：0 = 概览，1 / 2 = 全量列表。状态放在 VM 里并按详情页保存，
    // 进出专辑详情后仍回到原来那个列表，不会被局部 remember 丢掉。
    val fullView = vm.currentNmFullView
    // 只有网易云歌手详情页才有后续页可翻；本地歌手页本来就是全量
    val canPage = artistId > 0L &&
        vm.nmPage?.nmId == artistId && vm.nmPage?.nmKind == "artist"
    val followed = artistId > 0L && artistId in vm.artistFollowed

    Column(Modifier.fillMaxSize()) {
        TopBar(vm, trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBtn(
                    if (followed) Icons.Filled.Star else Icons.Outlined.Star,
                    if (followed) "取消关注" else "关注歌手",
                    // 26.12.17：以前两种状态都用默认 go.on，实心/空心几乎看不出差别。
                    // 关注 = 主体色实心亮起，未关注 = 灰色空心熄灭。
                    tint = if (followed) go.primary else go.muted,
                ) {
                    // 26.12.2：本地歌手没有 id 时按名字补一个，点击一定有效
                    if (artistId > 0L) vm.toggleFollowArtist(artistId)
                    else vm.toggleFollowArtistByName(name)
                }
                Box {
                    IconBtn(Icons.Outlined.MoreVert, "更多") { menu = true }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        val dismiss = { menu = false }
                        AppleMenuItem("播放") { dismiss(); if (songs.isNotEmpty()) vm.playSongs(songs, 0) }
                        AppleMenuItem("随机播放") { dismiss(); if (songs.isNotEmpty()) vm.playSongs(songs.shuffled(), 0) }
                        AppleMenuItem("下载") { dismiss(); vm.download(songs) }
                        AppleMenuItem("加入播放列表") { dismiss(); songs.forEach { vm.addToQueue(it) } }
                        AppleMenuItem("添加至歌单") { dismiss(); vm.pick(songs.map { it.ssid }, name, cover) }
                        AppleMenuItem("简介") { dismiss(); showIntro = true }
                    }
                }
            }
        })
        if (fullView == 0) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Box(
                        Modifier.fillMaxWidth().height(280.dp)
                            .combinedClickable(
                                onClick = { showCover = true },
                                onLongClick = {
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            saveHdCover(ctx, cover, name)
                                        }
                                        vm.toast(if (ok) "已保存高清封面" else "没有可用的封面原图")
                                    }
                                },
                            ),
                    ) {
                        AsyncImage(
                            model = cover?.let { hdCoverUrl(it, 1500) } ?: cover,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.15f),
                                        Color.Black.copy(alpha = 0.75f))
                                )
                            )
                        )
                        Column(
                            Modifier.align(Alignment.BottomStart)
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                        ) {
                            Txt(name, 28, color = Color.White, weight = FontWeight.Bold, maxLines = 2)
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                GoButton("播放", icon = Icons.Outlined.PlayArrow, primary = true) {
                                    if (songs.isNotEmpty()) vm.playSongs(songs, 0)
                                }
                                Spacer(Modifier.width(10.dp))
                                GoButton("随机播放", icon = Icons.Outlined.Shuffle) {
                                    if (songs.isNotEmpty()) vm.playSongs(songs.shuffled(), 0)
                                }
                            }
                        }
                    }
                }
                // Top Songs：概览只放 20 首；入口放在这一区**下方**
                if (songs.isNotEmpty()) {
                    item { AppleSectionTitle("热门歌曲") }
                    itemsIndexed(songs.take(20), key = { i, s -> "top$i#${s.ssid}" }) { i, song ->
                        AppleNumberedSong(vm, i + 1, song, songs)
                    }
                    // 26.12.17：文案不再带数字。26.12.16 修的是「第一页正好
                    // 20 首，旧版 `> 20` 才显示入口」——现在始终显示，进入后
                    // 滑到底会继续请求下一页。
                    item {
                        Txt(
                            "查看所有歌曲 ›",
                            13, color = go.primary, weight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                                .clickable { vm.setNmPageFullView(1) },
                        )
                    }
                }
                // 26.12.15：重复的「专辑」LazyRow 已删，只留一个专辑区；
                // 26.12.16：入口不再要求 >10 张，进入后触底继续翻页；
                // 26.12.17：标题不带张数，入口不带数字。
                if (albums.isNotEmpty()) {
                    item { AppleSectionTitle("专辑") }
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(albums.take(10),
                                key = { i, g -> "ea$i#${g.nmId}#${g.title}" }) { _, g ->
                                Column(Modifier.width(150.dp).clickable { onAlbum(g) }) {
                                    Cover(g.cover, Modifier.fillMaxWidth().aspectRatio(1f), 10.dp, hd = true)
                                    Spacer(Modifier.height(6.dp))
                                    Txt(g.title, 13, maxLines = 1)
                                }
                            }
                        }
                    }
                    item {
                        Txt(
                            "查看所有专辑 ›",
                            13, color = go.primary, weight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                                .clickable { vm.setNmPageFullView(2) },
                        )
                    }
                }
                // 关于
                item {
                    AppleSectionTitle("关于")
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        Txt(intro.ifBlank { "暂无简介" }, 13, color = go.muted, maxLines = 3)
                        Spacer(Modifier.height(6.dp))
                        Txt("更多", 13, color = go.primary,
                            modifier = Modifier.clickable { showIntro = true })
                    }
                }
                // 相似歌手
                if (vm.artistSimilar.isNotEmpty()) {
                    item { AppleSectionTitle("相似歌手") }
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            itemsIndexed(vm.artistSimilar,
                                key = { i, b -> "sim$i#${b.id}" }) { _, b ->
                                Column(
                                    Modifier.width(84.dp).clickable { onSimilar(b) },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Cover(b.cover, Modifier.size(84.dp).clip(CircleShape), 42.dp,
                                        circle = true, hd = true)
                                    Spacer(Modifier.height(6.dp))
                                    Txt(b.name, 12, maxLines = 1, align = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            ArtistFullListPager(
                vm = vm, mode = fullView, songs = songs, albums = albums,
                onAlbum = onAlbum, canPage = canPage,
                onBack = { vm.setNmPageFullView(0) },
            )
        }
    }
    if (showIntro) {
        IntroDialog(name, intro.ifBlank { "暂无简介" }, onArtistDetail) { showIntro = false }
    }
    if (showCover) {
        CoverViewer(cover, name, vm) { showCover = false }
    }
}

/**
 * 26.12.16：「查看所有歌曲 / 查看所有专辑」的全量列表。
 *
 * 顶部只有一行「‹ 返回」，不再有切换按钮；列表滑到底自动调用
 * [MainViewModel.loadMoreNmPage] 继续请求下一页，底部给加载中 / 已到底状态。
 * 本地歌手页（canPage=false）本来就是全量，不触发翻页。
 */
@Composable
private fun ArtistFullListPager(
    vm: MainViewModel,
    mode: Int,
    songs: List<Song>,
    albums: List<Group>,
    onAlbum: (Group) -> Unit,
    canPage: Boolean,
    onBack: () -> Unit,
) {
    val go = LocalGo.current
    // 26.12.23：处于全量列表时，系统返回先退回概览而不是直接退出歌手页
    androidx.activity.compose.BackHandler(enabled = true) { onBack() }
    val listState = rememberLazyListState()
    val count = if (mode == 1) songs.size else albums.size
    val hasMore = if (mode == 1) vm.nmPageSongsHasMore else vm.nmPageAlbumsHasMore
    val loadingMore = vm.nmPageLoadingMore
    val pagerKind = if (mode == 1) 0 else 1
    val atBottom by remember(mode, count) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 3
        }
    }
    // 触底 → 下一页。key 里带 count：新页回来后列表变长会重新判定，
    // 配合 hasMore / loadingMore 守卫，不会无限连发，也不会「不请求了」。
    LaunchedEffect(atBottom, count, mode) {
        if (atBottom && canPage && hasMore && !vm.nmPageLoadingMore) {
            vm.loadMoreNmPage(pagerKind)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt("‹ 返回", 15, color = go.primary, weight = FontWeight.SemiBold,
                modifier = Modifier.clickable { onBack() })
            Spacer(Modifier.weight(1f))
            Txt(
                if (mode == 1) "所有歌曲" else "所有专辑",
                13, color = go.muted,
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            if (mode == 1) {
                itemsIndexed(songs, key = { i, x -> "all$i#${x.ssid}" }) { i, song ->
                    AppleNumberedSong(vm, i + 1, song, songs)
                }
            } else {
                itemsIndexed(albums.chunked(2),
                    key = { i, r -> "ar$i#" + r.joinToString { "${it.nmId}${it.title}" } }) { _, row ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        row.forEach { g ->
                            Column(Modifier.weight(1f).clickable { onAlbum(g) }) {
                                Cover(g.cover,
                                    Modifier.fillMaxWidth().aspectRatio(1f), 10.dp, hd = true)
                                Spacer(Modifier.height(6.dp))
                                Txt(g.title, 13, maxLines = 1)
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            item {
                Box(
                    Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        loadingMore -> CircularProgressIndicator(
                            color = go.primary, modifier = Modifier.size(22.dp))
                        canPage && hasMore -> Txt("上拉加载更多…", 12, color = go.muted)
                        else -> Txt("已显示全部", 12, color = go.muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppleSectionTitle(t: String) {
    val go = LocalGo.current
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HigSectionTitle(t, go, Modifier.weight(1f))
        Icon(Icons.Outlined.MoreVert, null, tint = go.muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun AppleMenuItem(text: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Txt(text, 14) },
        onClick = onClick,
    )
}

@Composable
private fun IntroDialog(title: String, body: String, onFull: () -> Unit, onClose: () -> Unit) {
    val go = LocalGo.current
    // 26.12.2：可滑动的卡片式弹窗（原来一段纯文字 + 两个挤在一起的小按钮）
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(go.surface)
                .padding(horizontal = 22.dp, vertical = 18.dp),
        ) {
            Box(
                Modifier.width(38.dp).height(4.dp).clip(RoundedCornerShape(2.dp))
                    .background(go.muted.copy(alpha = 0.35f))
                    .align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(title, 19, Modifier.weight(1f), weight = FontWeight.Bold, maxLines = 2)
                IconBtn(Icons.Outlined.Close, "关闭", size = 32.dp) { onClose() }
            }
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier.fillMaxWidth().heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Txt(body, 15, color = go.on)
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IntroButton("关闭", false, Modifier.weight(1f)) { onClose() }
                IntroButton("查看完整简介", true, Modifier.weight(1f)) { onClose(); onFull() }
            }
        }
    }
}

/** 26.12.2：点封面看大图，长按之外的保存入口也放这里 */
@Composable
private fun CoverViewer(
    url: String?,
    name: String,
    vm: MainViewModel,
    onClose: () -> Unit,
) {
    val go = LocalGo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(go.surface).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AsyncImage(
                model = url?.let { hdCoverUrl(it, 2000) } ?: url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                    .clip(RoundedCornerShape(16.dp)).background(go.surfaceHi),
            )
            Spacer(Modifier.height(14.dp))
            Txt(name, 15, weight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IntroButton("关闭", false, Modifier.weight(1f)) { onClose() }
                IntroButton("保存图片", true, Modifier.weight(1f)) {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { saveHdCover(ctx, url, name) }
                        vm.toast(if (ok) "已保存高清封面" else "没有可用的封面原图")
                    }
                }
            }
        }
    }
}

@Composable
private fun IntroButton(
    text: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val go = LocalGo.current
    Box(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(if (primary) go.primary else go.surfaceHi)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Txt(text, 14, color = if (primary) OnPrimary else go.on,
            weight = FontWeight.SemiBold)
    }
}

/**
 * 26.12.7：大图保存统一取「短边 ≥ 1000」的最高清晰度版本。
 *
 * 旧版两个保存入口都是「第一个能下下来的地址就存」：网易云 `picUrl` 常带
 * `?param=300y300`，或不带参数时 CDN 默认回 300×300，于是长按存下来的
 * 就是 300×300 低清图，而不是界面大图用的 1000×1000。
 *
 * 现在按 1000 → 1500 → 2000 → 3000 → 去参数原图 → 原地址的顺序逐个试，
 * 每个都带 UA/Referer，并用 `inJustDecodeBounds` 解码真实尺寸：
 *  · 短边 ≥ 1000 立刻采用（用户要的 1000×1000）；
 *  · 全都不够时保留短边最大的那张，不再把 300×300 当成成功结果。
 */
fun bestCoverBytes(urls: List<String>): ByteArray? {
    val raw = urls.asSequence()
        .map { it.trim() }
        .filter { it.startsWith("http", ignoreCase = true) }
        .map { if (it.startsWith("http://")) "https://" + it.removePrefix("http://") else it }
        .distinct()
        .toList()
    if (raw.isEmpty()) return null
    val candidates = raw.flatMap { u ->
        listOfNotNull(
            hdCoverUrl(u, 1000), hdCoverUrl(u, 1500), hdCoverUrl(u, 2000),
            hdCoverUrl(u, 3000), u.substringBefore('?'), u,
        )
    }.distinct()
    var best: ByteArray? = null
    var bestShort = 0
    for (u in candidates) {
        val b = runCatching {
            val req = okhttp3.Request.Builder().url(u)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 GoMusic")
                .header("Referer", "https://music.163.com/")
                .build()
            Http.downloadClient.newCall(req).execute().use { r ->
                if (!r.isSuccessful) null
                else r.body?.bytes()?.takeIf { it.size > 1024 }
            }
        }.getOrNull() ?: continue
        val op = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, op)
        val short = minOf(op.outWidth, op.outHeight)
        if (short <= 0) continue
        if (short > bestShort) { best = b; bestShort = short }
        if (short >= 1000) break
    }
    return best
}

/**
 * 26.12.2：长按大图 / 大图弹窗保存封面。
 *
 * 必须在 IO 线程调用（Http.fetch 是同步网络请求，之前在主线程被
 * NetworkOnMainThreadException 吞掉 → 永远提示「没有可用的封面原图」）。
 * 26.12.7：http 图统一走 bestCoverBytes（1000×1000 档 + 实际尺寸校验），
 * 不再「原地址第一、下到就存」把 300×300 当成功；content:// / file:// /
 * 本地路径直接读字节。
 */
fun saveHdCover(ctx: Context, url: String?, name: String): Boolean = runCatching {
    val bytes = readCoverBytes(ctx, url) ?: return false
    if (bytes.isEmpty()) return false
    val safe = name.replace(Regex("[\\/:*?\"<>|\n\r\t]"), "_").take(60).ifBlank { "cover" }
    val mime = SongTags.imageMime(bytes).ifBlank { "image/jpeg" }
    val ext = if (mime.contains("png")) "png" else "jpg"
    if (Build.VERSION.SDK_INT >= 29) {
        val cv = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "$safe.$ext")
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/GoMusic/封面")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv
        ) ?: return false
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
        cv.clear()
        cv.put(MediaStore.Downloads.IS_PENDING, 0)
        ctx.contentResolver.update(uri, cv, null, null)
    } else {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "GoMusic/封面",
        )
        if (!dir.exists()) dir.mkdirs()
        FileOutputStream(File(dir, "$safe.$ext")).use { it.write(bytes) }
    }
    true
}.getOrDefault(false)

private fun readCoverBytes(ctx: Context, url: String?): ByteArray? {
    if (url.isNullOrBlank()) return null
    if (url.startsWith("http")) {
        // 26.12.7：不再「原地址第一、下到就存」，统一按高清档 + 实际尺寸校验
        return bestCoverBytes(listOf(url))
    }
    val uri = when {
        url.startsWith("content://") || url.startsWith("file://") || url.startsWith("data:") ->
            Uri.parse(url)
        else -> Uri.fromFile(File(url))
    }
    if (url.startsWith("data:")) return null
    return runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: if (uri.scheme == null || uri.scheme == "file")
                File(uri.path.orEmpty()).takeIf { it.exists() }?.readBytes()
            else null
    }.getOrNull()
}

/** 26.11.101：设置页图三风格 —— 红色分组小标题 + 0.5pt 分隔线 */
@Composable
fun IosSectionTitle(t: String) {
    val go = LocalGo.current
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(go.separator))
        Spacer(Modifier.height(10.dp))
        Txt(S(t), 13, color = go.primary, weight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
    }
}
