package de.myocd.gomusic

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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * 26.11.101：资料库页（原电台页整体替换）。
 *
 * 扫描整台设备所有音频（含下载歌曲），读文件内置元信息，按歌手 / 专辑分组，
 * 没有元信息的归「未知」；支持搜索、多选、批量加入歌单 / 播放列表 / 新建歌单。
 * 这些歌曲 ssid 是 `dev:` 前缀，明确不参与云端歌单上传。
 */
@Composable
fun LibraryPage(vm: MainViewModel) {
    val go = LocalGo.current
    // 每次进入都重扫一次；MediaStore 变化由 VM 的 ContentObserver 实时兜底
    LaunchedEffect(Unit) { vm.scanLibrary() }
    var showCreate by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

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
                Spacer(Modifier.width(10.dp))
            }
            IconBtn(Icons.Outlined.Refresh, S("重新扫描")) { vm.scanLibrary() }
        }

        // ---------- 搜索 ----------
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(go.surfaceHi)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            BasicTextField(
                value = vm.libraryQuery,
                onValueChange = { vm.setLibraryQuery(it) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(color = go.on, fontSize = 14.sp),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (vm.libraryQuery.isEmpty()) {
                        Text(S("搜索歌名或歌手"), fontSize = 14.sp, color = go.muted)
                    }
                    inner()
                },
            )
        }
        Spacer(Modifier.height(10.dp))

        // ---------- 分组切换 ----------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(S("全部歌曲"), S("按歌手"), S("按专辑")).forEachIndexed { i, t ->
                GoButton(t, primary = vm.libraryGroup == i) { vm.setLibraryGroup(i) }
            }
        }
        Spacer(Modifier.height(8.dp))

        // ---------- 批量操作条 ----------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(
                if (vm.librarySelected.isEmpty()) S("全部歌曲") + " ${filtered.size}"
                else S("已选") + " ${vm.librarySelected.size}",
                12, color = go.muted,
            )
            Spacer(Modifier.weight(1f))
            GoButton(if (vm.librarySelected.isEmpty()) S("全选") else S("取消选择")) {
                if (vm.librarySelected.isEmpty()) vm.librarySelectAll(filtered)
                else vm.libraryClearSelection()
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GoButton(S("播放")) { vm.libraryPlay(filtered) }
            GoButton(S("加入播放列表")) { vm.libraryAddSelectedToQueue(filtered) }
            GoButton(S("加入歌单")) { vm.libraryAddSelectedToPlaylist(filtered) }
            GoButton(S("新建歌单并加入")) {
                newName = ""
                showCreate = true
            }
        }
        Spacer(Modifier.height(6.dp))

        // ---------- 列表 ----------
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Txt(if (vm.libraryBusy) S("正在加载") else S("还没有下载歌曲"), 14, color = go.muted)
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
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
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
                Modifier.clip(RoundedCornerShape(18.dp))
                    .background(go.surface)
                    .padding(18.dp),
            ) {
                Txt(S("新建歌单并加入"), 17, weight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(go.surfaceHi).padding(horizontal = 12.dp, vertical = 11.dp),
                ) {
                    BasicTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(color = go.on, fontSize = 14.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GoButton(S("取消")) { showCreate = false }
                    GoButton(S("确定"), primary = true) {
                        if (vm.libraryCreatePlaylist(newName.trim(), filtered)) showCreate = false
                    }
                }
            }
        }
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
        Cover(song.coverUrl, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)), 8.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Txt(song.title, 14, maxLines = 1)
            Spacer(Modifier.height(2.dp))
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
