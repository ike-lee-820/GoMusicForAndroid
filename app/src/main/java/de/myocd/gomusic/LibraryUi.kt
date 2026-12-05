@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package de.myocd.gomusic

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * 26.12.9：资料库页紧凑化 + 缓存/删除。
 *
 * 旧的 2×2 大卡片 + 整行分段控件 + 独立「新建歌单」占掉近 140dp 纵向空间，
 * 现在压成一行 30dp 分段 + 一行 30dp 可横滑工具条，列表多出两行。
 * 数据只在启动扫描一次、手动刷新全量重扫、下载完成/导入插入单曲时变化。
 */
@Composable
fun LibraryPage(vm: MainViewModel) {
    val go = LocalGo.current
    val ctx = LocalContext.current
    // 26.12.22：进资料库自动引导「所有文件访问权限」，拿到后由
    // MainActivity 回调 vm.onAllFilesAccessResult() 全盘重扫
    LaunchedEffect(Unit) {
        vm.scanLibrary()
        vm.requestAllFilesAccess()
    }
    val needAllFiles = !StorageAccess.allFilesGranted(ctx)
    var showCreate by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var actionSong by remember { mutableStateOf<Song?>(null) }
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
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HigPageTitle(S("资料库"), go)
            Spacer(Modifier.weight(1f))
            if (vm.libraryBusy) {
                CircularProgressIndicator(
                    color = go.primary, modifier = Modifier.size(16.dp), strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(6.dp))
            }
            LibIconButton(Icons.Outlined.Add, S("导入音频")) {
                importLauncher.launch(
                    // 26.12.39：去掉 application/octet-stream，文件选择器不再把视频列进来
                    arrayOf("audio/*", "application/ogg", "application/x-flac"),
                )
            }
            Spacer(Modifier.width(6.dp))
            // 26.12.9：只有这里会全量重扫；进页面 / MediaStore 变化都不再自动刷新
            LibIconButton(Icons.Outlined.Refresh, S("重新扫描")) { vm.scanLibrary(force = true) }
        }

        // ---------- 26.12.22：所有文件访问权限（缺才显示，30dp 紧凑条） ----------
        if (needAllFiles) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(go.primary.copy(alpha = 0.10f))
                    .clickable { vm.requestAllFilesAccess(force = true) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Add, null, tint = go.primary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(8.dp))
                Txt(S("开启完整文件访问以扫描全部音频"), 12, Modifier.weight(1f), color = go.on)
                Txt(S("开启"), 12, color = go.primary)
            }
        }

        // ---------- 搜索 ----------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(go.surfaceHi)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = go.muted, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = vm.libraryQuery,
                onValueChange = { vm.libraryQuery = it },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(color = go.on, fontSize = 14.sp),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (vm.libraryQuery.isEmpty()) {
                        Box(Modifier.fillMaxWidth()) { Txt(S("搜索"), 14, color = go.muted) }
                    }
                    inner()
                },
            )
        }
        Spacer(Modifier.height(8.dp))

        // ---------- 分组切换（紧凑 30dp） ----------
        LibSegmented(vm.libraryGroup) { vm.libraryGroup = it }
        Spacer(Modifier.height(6.dp))

        // ---------- 计数 / 全选 / 工具条（合并成两行） ----------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(
                if (vm.librarySelected.isEmpty()) S("全部歌曲") + " ${filtered.size}"
                else S("已选") + " ${vm.librarySelected.size}",
                12, color = go.muted,
            )
            Spacer(Modifier.weight(1f))
            LibMini(if (vm.librarySelected.isEmpty()) S("全选") else S("取消选择")) {
                if (vm.librarySelected.isEmpty()) vm.librarySelectAll(filtered)
                else vm.libraryClearSelection()
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LibMini(S("播放")) { vm.libraryPlay(filtered) }
            LibMini(S("随机")) { if (filtered.isNotEmpty()) vm.libraryPlay(filtered.shuffled()) }
            LibMini(S("队列")) { vm.libraryAddSelectedToQueue(filtered) }
            LibMini(S("歌单")) { vm.libraryAddSelectedToPlaylist(filtered) }
            LibMini(S("新建")) { newName = ""; showCreate = true }
            if (vm.librarySelected.isNotEmpty()) {
                LibMini(S("移除"), danger = true) { vm.libraryRemove(emptyList()) }
            }
        }
        Spacer(Modifier.height(6.dp))

        // ---------- 列表 ----------
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(if (vm.libraryBusy) S("正在加载") else S("没有音频"), 14, color = go.muted)
                    Spacer(Modifier.height(10.dp))
                    LibMini(S("导入本地音频")) {
                        importLauncher.launch(arrayOf("audio/*", "application/ogg", "application/x-flac"))
                    }
                    Spacer(Modifier.height(8.dp))
                    LibMini(S("重新扫描")) { vm.scanLibrary(force = true) }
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
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Txt(name, 14, weight = FontWeight.SemiBold, maxLines = 1)
                                Spacer(Modifier.width(8.dp))
                                Txt("${songs.size} " + S("首"), 12, color = go.muted)
                            }
                        }
                    }
                    items(songs, key = { it.ssid }) { song ->
                        LibrarySongRow(vm, song, filtered) { actionSong = song }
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
                    LibMini(S("取消"), Modifier.weight(1f)) { showCreate = false }
                    LibMini(S("确定"), Modifier.weight(1f), primary = true) {
                        if (vm.libraryCreatePlaylist(newName.trim(), filtered)) showCreate = false
                    }
                }
            }
        }
    }

    // 长按单曲：移出资料库 / 删除本地文件。隐藏集合持久化，重扫也不会回来
    actionSong?.let { s ->
        Dialog(onDismissRequest = { actionSong = null }) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .background(go.surface).padding(20.dp),
            ) {
                Txt(s.title, 17, weight = FontWeight.Bold, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                Txt(s.artist, 12, color = go.muted, maxLines = 1)
                Spacer(Modifier.height(16.dp))
                LibMini(S("移出资料库"), Modifier.fillMaxWidth()) {
                    vm.libraryRemove(listOf(s)); actionSong = null
                }
                Spacer(Modifier.height(8.dp))
                LibMini(S("删除本地文件"), Modifier.fillMaxWidth(), danger = true) {
                    vm.libraryRemove(listOf(s), deleteFiles = true); actionSong = null
                }
                Spacer(Modifier.height(8.dp))
                LibMini(S("取消"), Modifier.fillMaxWidth()) { actionSong = null }
            }
        }
    }
}

@Composable
private fun LibSegmented(selected: Int, onChange: (Int) -> Unit) {
    val go = LocalGo.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(go.surfaceHi)
            .padding(2.dp),
    ) {
        listOf(S("全部歌曲"), S("按歌手"), S("按专辑")).forEachIndexed { i, t ->
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .background(if (selected == i) go.primary else Color.Transparent)
                    .clickable { onChange(i) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Txt(
                    t, 12,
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
        Modifier.size(30.dp).clip(RoundedCornerShape(9.dp))
            .background(go.surfaceHi).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = go.primary, modifier = Modifier.size(17.dp))
    }
}

/** 紧凑小 chip：替代 2×2 大卡片，整排只占 30dp */
@Composable
private fun LibMini(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val go = LocalGo.current
    val bg = when {
        primary -> go.primary
        danger -> go.primary.copy(alpha = 0.12f)
        else -> go.surfaceHi
    }
    val fg = when {
        primary -> OnPrimary
        danger -> go.primary
        else -> go.on
    }
    Box(
        modifier.clip(RoundedCornerShape(9.dp)).background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, 12, color = fg, maxLines = 1) }
}

@Composable
private fun LibrarySongRow(
    vm: MainViewModel,
    song: Song,
    all: List<Song>,
    onLong: () -> Unit,
) {
    val go = LocalGo.current
    val selected = song.ssid in vm.librarySelected
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) go.primary.copy(alpha = 0.10f) else go.surface)
            .combinedClickable(
                onClick = { vm.playSongs(all, all.indexOf(song).coerceAtLeast(0)) },
                onLongClick = onLong,
            )
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(song.coverUrl, Modifier.size(42.dp).clip(RoundedCornerShape(9.dp)), 9.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Txt(song.title, 14, weight = FontWeight.Medium, maxLines = 1)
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
