@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package de.myocd.gomusic

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import java.io.ByteArrayOutputStream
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
    val cover = list.firstNotNullOfOrNull { it.coverUrl }
    AppleAlbumBody(
        vm = vm,
        title = s.album.ifBlank { "未知专辑" },
        artist = s.artist,
        cover = cover,
        songs = list,
        intro = vm.intro?.desc.orEmpty(),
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
    val img = info?.image?.takeIf { it.isNotBlank() } ?: list.firstNotNullOfOrNull { it.coverUrl }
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
    LaunchedEffect(s.kind, s.id) {
        vm.ensureNmPage(s)
        if (s.kind == "artist") {
            vm.loadArtistSocial(s.id)
            vm.loadIntro(Screen.ArtistIntro(s.id, s.title, s.cover))
        } else if (s.kind == "album") {
            vm.loadIntro(Screen.AlbumIntro(s.id, s.title, s.cover, s.artist))
        }
    }
    val cover = vm.nmPageCover ?: s.cover
    val songs = vm.nmPageSongs
    if (s.kind != "artist" && s.kind != "album") {
        // 歌单页不在本次改版范围内，保留原来的列表样式
        NmSongsPage(vm, s)
        return
    }
    if (s.kind == "artist") {
        AppleArtistBody(
            vm = vm, name = s.title, cover = cover, songs = songs,
            albums = vm.nmPageAlbums, intro = vm.intro?.desc.orEmpty(),
            artistId = s.id,
            onAlbum = { g -> vm.openNmGroup(g) },
            onArtistDetail = { vm.openArtistIntro(s.id, s.title, cover) },
            onSimilar = { b -> vm.openNmGroup(Group(b.name, "", b.cover, emptyList(),
                source = SRC_NETEASE, nmId = b.id, nmKind = "artist")) },
        )
    } else {
        AppleAlbumBody(
            vm = vm, title = s.title, artist = vm.nmPageSubtitle, cover = cover,
            songs = songs, intro = vm.intro?.desc.orEmpty(),
            onArtist = {
                val aid = songs.firstNotNullOfOrNull {
                    it.nmArtistId.takeIf { v -> v > 0 }
                } ?: 0L
                val an = vm.nmPageSubtitle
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
    var menu by remember { mutableStateOf(false) }
    var showIntro by remember { mutableStateOf(false) }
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
                    // 长按大图自动下载最清晰版本
                    Cover(
                        cover,
                        Modifier.size(w).aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = { showIntro = true },
                                onLongClick = {
                                    vm.toast(
                                        if (saveHdCover(ctx, cover, title)) "已保存高清封面"
                                        else "没有可用的封面原图"
                                    )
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
                            Txt("更多", 13, color = go.on, weight = FontWeight.Bold,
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
            itemsIndexed(songs, key = { _, s -> s.ssid }) { i, song ->
                AppleNumberedSong(vm, i + 1, song, songs)
            }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                    Txt("${songs.size} 首歌曲", 13, color = go.muted)
                    Txt("来自本地资料库与已下载歌曲", 12, color = go.muted)
                }
            }
        }
    }
    if (showIntro) {
        IntroDialog(title, intro.ifBlank { "暂无简介" }, onIntroPage) { showIntro = false }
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
    var menu by remember { mutableStateOf(false) }
    var showIntro by remember { mutableStateOf(false) }
    val followed = artistId in vm.artistFollowed

    Column(Modifier.fillMaxSize()) {
        TopBar(vm, trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 星标 = 关注该歌手
                IconBtn(
                    if (followed) Icons.Filled.Star else Icons.Outlined.Star,
                    if (followed) "取消关注" else "关注歌手",
                ) { vm.toggleFollowArtist(artistId) }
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
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Box(
                    Modifier.fillMaxWidth().height(280.dp)
                        .combinedClickable(
                            onClick = { showIntro = true },
                            onLongClick = {
                                vm.toast(
                                    if (saveHdCover(ctx, cover, name)) "已保存高清封面"
                                    else "没有可用的封面原图"
                                )
                            },
                        ),
                ) {
                    AsyncImage(
                        model = cover?.let { hdCoverUrl(it, 1500) },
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
                        Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp, vertical = 16.dp),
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
            // Top Songs
            if (songs.isNotEmpty()) {
                item { AppleSectionTitle("热门歌曲") }
                itemsIndexed(songs.take(5), key = { _, s -> "top${s.ssid}" }) { i, song ->
                    AppleNumberedSong(vm, i + 1, song, songs)
                }
            }
            // Essential Albums / Albums
            if (albums.isNotEmpty()) {
                item { AppleSectionTitle("精选专辑") }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(albums.take(10), key = { "ea${it.nmId}${it.title}" }) { g ->
                            Column(Modifier.width(150.dp).clickable { onAlbum(g) }) {
                                Cover(g.cover, Modifier.fillMaxWidth().aspectRatio(1f), 10.dp, hd = true)
                                Spacer(Modifier.height(6.dp))
                                Txt(g.title, 13, maxLines = 1)
                            }
                        }
                    }
                }
                item { AppleSectionTitle("专辑") }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(albums.take(12), key = { "al${it.nmId}${it.title}" }) { g ->
                            Column(Modifier.width(126.dp).clickable { onAlbum(g) }) {
                                Cover(g.cover, Modifier.fillMaxWidth().aspectRatio(1f), 10.dp, hd = true)
                                Spacer(Modifier.height(6.dp))
                                Txt(g.title, 12, maxLines = 1)
                            }
                        }
                    }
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
                        items(vm.artistSimilar, key = { "sim${it.id}" }) { b ->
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
    }
    if (showIntro) {
        IntroDialog(name, intro.ifBlank { "暂无简介" }, onArtistDetail) { showIntro = false }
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
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.clip(RoundedCornerShape(18.dp)).background(go.surface)
                .padding(20.dp),
        ) {
            Txt(title, 18, weight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Txt(body, 14, color = go.on)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GoButton("关闭") { onClose() }
                GoButton("查看完整简介", primary = true) { onClose(); onFull() }
            }
        }
    }
}

/** 长按大图：去掉缩略参数取最清晰原图，存到 Download/GoMusic/封面/ */
fun saveHdCover(ctx: Context, url: String?, name: String): Boolean = runCatching {
    val u = url?.takeIf { it.startsWith("http") }?.let { hdCoverUrl(it, 3000) }
        ?: return false
    val buf = ByteArrayOutputStream()
    Http.fetch(u, buf, null)
    val bytes = buf.toByteArray()
    if (bytes.isEmpty()) return false
    val safe = name.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").take(60).ifBlank { "cover" }
    if (Build.VERSION.SDK_INT >= 29) {
        val cv = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "$safe.jpg")
            put(MediaStore.Downloads.MIME_TYPE, "image/jpeg")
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
        FileOutputStream(File(dir, "$safe.jpg")).use { it.write(bytes) }
    }
    true
}.getOrDefault(false)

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
