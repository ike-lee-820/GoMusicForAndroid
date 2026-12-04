package de.myocd.gomusic

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * 26.12.2：资料库页重做。
 *
 * 分段控件 + 卡片式操作按钮替代原来一堆挤在一起的小 GoButton；
 * 标题栏新增「导入本地音频」——通过系统文件选择器选中的音频会被持久化授权，
 * 不再依赖 MediaStore 是否索引，也能把任意目录里的文件加进资料库。
 */
@Composable
fun LibraryPage(vm: MainViewModel) {
    val go = LocalGo.current
    LaunchedEffect(Unit) { vm.scanLibrary() }
    var showCreate by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> vm.importLocalAudio(uris) }

    val q = vm.libraryQuery.trim()
    val filtered = remember(vm.librarySongs, q) {
        if (q.isBlank()) vm.librarySongs
        else vm.librarySongs.filter {
            it.title.contains(q, true) || it.artist.contains(q, true) ||
                it.album.contains(q, true)
        }
    }
    val groups: List<Pair<String, List<Song>>> = remember(filtered, vm.libraryGroup) {
        when (vm.libraryGroup) {
            1 -> filtered.groupBy { LocalLibrary.key(it.artist) }
            2 -> filtered.groupBy { LocalLibrary.key(it.album) }
            else -> emptyMap()
        }.toList().sortedWith(
            compareBy<Pair<String, List<Song>>> { it.first == LocalLibrary.UNKNOWN }
                .thenBy { it.first }
        ).ifEmpty { listOf("" to filtered) }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // ---------- 标题栏 ----------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HigPageTitle(S("资料库"), go)
            Spacer(Modifier.weight(1f))
            if (vm.libraryBusy) {
                CircularProgressIndicator(
                    color = go.primary, modifier = Modifier.size(18.dp), strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
            }
            LibIconButton(Icons.Outlined.Add, S("导入音频")) {
                importLauncher.launch(
                    arrayOf("audio/*", "application/ogg", "application/x-flac", "application/octet-stream"),
                )
            }
            Spacer(Modifier.width(6.dp))
            LibIconButton(Icons.Outlined.Refresh, S("重新扫描")) { vm.scanLibrary() }
        }

        // ---------- 搜索 ----------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(go.surfaceHi)
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = go.muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = vm.libraryQuery,
                onValueChange = { vm.libraryQuery = it },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(color = go.on, fontSize = 14.sp),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (vm.libraryQuery.isEmpty()) {
                        Box(Modifier.fillMaxWidth()) {
                            Txt(S("搜索"), 14, color = go.muted)
                        }
                    }
                    inner()
                },
            )
        }
        Spacer(Modifier.height(10.dp))

        // ---------- 分组切换（iOS 分段控件） ----------
        LibSegmented(vm.libraryGroup) { vm.libraryGroup = it }
        Spacer(Modifier.height(10.dp))

        // ---------- 计数 / 全选 ----------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(
                if (vm.librarySelected.isEmpty()) S("全部歌曲") + " ${filtered.size}"
                else S("已选") + " ${vm.librarySelected.size}",
                13, color = go.muted, weight = FontWeight.Medium,
            )
            Spacer(Modifier.weight(1f))
            LibTextButton(if (vm.librarySelected.isEmpty()) S("全选") else S("取消选择")) {
                if (vm.librarySelected.isEmpty()) vm.librarySelectAll(filtered)
                else vm.libraryClearSelection()
            }
        }
        Spacer(Modifier.height(8.dp))

        // ---------- 操作（2×2 卡片） ----------
        Column(Modifier.padding(horizontal = 16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibAction(Icons.Outlined.PlayArrow, S("播放"), Modifier.weight(1f), primary = true) {
                    vm.libraryPlay(filtered)
                }
                LibAction(Icons.Outlined.Shuffle, S("随机播放"), Modifier.weight(1f)) {
                    if (filtered.isNotEmpty()) vm.libraryPlay(filtered.shuffled())
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibAction(Icons.Outlined.Add, S("加入播放列表"), Modifier.weight(1f)) {
                    vm.libraryAddSelectedToQueue(filtered)
                }
                LibAction(Icons.Outlined.Add, S("加入歌单"), Modifier.weight(1f)) {
                    vm.libraryAddSelectedToPlaylist(filtered)
                }
            }
            Spacer(Modifier.height(8.dp))
            LibAction(Icons.Outlined.Add, S("新建歌单并加入"), Modifier.fillMaxWidth()) {
                newName = ""
                showCreate = true
            }
        }
        Spacer(Modifier.height(10.dp))

        // ---------- 列表 ----------
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(if (vm.libraryBusy) S("正在加载") else S("没有音频"), 14, color = go.muted)
                    Spacer(Modifier.height(12.dp))
                    LibTextButton(S("导入本地音频")) {
                        importLauncher.launch(arrayOf("audio/*", "application/octet-stream"))
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                groups.forEach { (name, songs) ->
                    if (vm.libraryGroup != 0 && name.isNotEmpty()) {
                        item(key = "head$name") {
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(go.surfaceHi.copy(alpha = 0.5f))
                                    .padding(horizontal = 16.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Txt(name, 15, weight = FontWeight.SemiBold, maxLines = 1)
                                Spacer(Modifier.width(8.dp))
                                Txt("${songs.size} " + S("首"), 12, color = go.muted)
                            }
                        }
                    }
                    items(songs, key = { it.ssid }) { song ->
                        LibrarySongRow(vm, song, filtered)
                    }
                }
            }
        }
    }

    if (showCreate) {
        Dialog(onDismissRequest = { showCreate = false }) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .background(go.surface).padding(20.dp),
            ) {
                Txt(S("新建歌单并加入"), 18, weight = FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(go.surfaceHi).padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    BasicTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(color = go.on, fontSize = 15.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LibTextButton(S("取消"), Modifier.weight(1f)) { showCreate = false }
                    LibAction(Icons.Outlined.Add, S("确定"), Modifier.weight(1f), primary = true) {
                        if (vm.libraryCreatePlaylist(newName.trim(), filtered)) showCreate = false
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 26.12.2 新控件

@Composable
private fun LibSegmented(selected: Int, onChange: (Int) -> Unit) {
    val go = LocalGo.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(go.surfaceHi)
            .padding(3.dp),
    ) {
        listOf(S("全部歌曲"), S("按歌手"), S("按专辑")).forEachIndexed { i, t ->
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                    .background(if (selected == i) go.primary else Color.Transparent)
                    .clickable { onChange(i) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Txt(
                    t, 13,
                    color = if (selected == i) OnPrimary else go.muted,
                    weight = if (selected == i) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun LibIconButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    val go = LocalGo.current
    Box(
        Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
            .background(go.surfaceHi).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = go.primary, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun LibTextButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val go = LocalGo.current
    Box(
        modifier.clip(RoundedCornerShape(10.dp))
            .background(go.surfaceHi).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Txt(text, 13, color = go.primary, weight = FontWeight.Medium)
    }
}

@Composable
private fun LibAction(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val go = LocalGo.current
    val fg = if (primary) OnPrimary else go.on
    Row(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(if (primary) go.primary else go.surfaceHi)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = if (primary) fg else go.primary, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(7.dp))
        Txt(text, 13, color = fg, weight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun LibrarySongRow(vm: MainViewModel, song: Song, all: List<Song>) {
    val go = LocalGo.current
    val selected = song.ssid in vm.librarySelected
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) go.primary.copy(alpha = 0.10f) else go.surface)
            .clickable { vm.playSongs(all, all.indexOf(song).coerceAtLeast(0)) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(song.coverUrl, Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)), 10.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Txt(song.title, 14, weight = FontWeight.Medium, maxLines = 1)
            Spacer(Modifier.height(3.dp))
            Txt(
                listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · "),
                12, color = go.muted, maxLines = 1,
            )
        }
        Checkbox(
            checked = selected,
            onCheckedChange = { vm.toggleLibrarySelect(song.ssid) },
        )
    }
}
