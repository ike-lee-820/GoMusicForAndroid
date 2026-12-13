@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package de.myocd.gomusic

import kotlin.math.abs
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.animateFloatAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlin.math.asin

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.composed
import android.view.SurfaceView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path

private const val PI_F = 3.14159265f

/**
 * 相邻两行的纵向间距（dp）——这就是「行距」。
 * 与可见行数此消彼长：间距越大，一屏能放的歌词越少。
 */
private const val ARC_ROW_SPACING_DP = 63f

/**
 * 显示译文时行距的放大倍数。
 * 一行变成「原句 + 译文」两块，比原来高一截，行距不放大的话相邻两行会叠住。
 */
private const val ARC_ROW_SPACING_TRANS_MUL = 1.6f

/**
 * 最外侧那行的最大倾斜角（度）。
 *
 * 圆心半径不再拍脑袋给倍数，而是由这个角度反推：
 *   r = 可见行数 × 行距 ÷ 最大倾斜角 × [ARC_RADIUS_BOOST]
 * 这样不管行距、屏幕怎么变，弧的弯曲程度始终稳定在能看清的一档，
 * 也不会因为半径过大把弧压成一条直线。
 */
private const val ARC_MAX_TILT_DEG = 20f

/**
 * 圆心远近的倍数：1.0 = 按倾角刚好算出的半径（最外侧行倾角 = [ARC_MAX_TILT_DEG]）。
 *
 * 注意方向：**越大圆心越远，弧越平**。之前这里是 1.3，弧被压得接近直线，
 * 看着就像圆心跑到了很远的地方。取 0.8 把圆心拉回来，
 * 最外侧行倾角约 25°，弧看得出来。
 */
private const val ARC_RADIUS_BOOST = 0.8f

/**
 * 横屏专用：行距比竖屏小，一屏能看到的歌词行数更多。
 * 控制区移到顶部后歌词区变宽了，行距缩小也不会显得挤。
 */
private const val ARC_ROW_SPACING_DP_WIDE = 78f

/** 横屏歌词字号：当前句 / 其他行，比竖屏大一号 */
private const val ARC_CUR_SP_WIDE = 23f
private const val ARC_OTHER_SP_WIDE = 18f

/**
 * 横屏专用圆心倍数。
 *
 * 之前是 3.2 —— 圆心越远弧越平，3.2 倍把弧压成了几乎一条直线，
 * 这就是「圆心过远」的由来。取 0.7 把圆心拉回来，弧的弯曲看得出来。
 */
private const val ARC_RADIUS_BOOST_WIDE = 0.7f

/** 横屏至少显示的行数（当前句上下各这么多），保证一屏能看到足够歌词 */
private const val ARC_MIN_SPAN_WIDE = 4

/**
 * 横屏歌词整体上移的距离（dp）。
 *
 * 歌词容器是垂直居中的，但内容区带 statusBars / navigationBars 留白，
 * 容器中心会比屏幕中线偏下，当前句看着就不在中线上。
 * 这里把差值补回来，让当前句对齐屏幕中线；觉得偏高偏低就调这个数。
 */
private const val ARC_LYRIC_LIFT_WIDE = 14f

/**
 * 拖动灵敏度。行距越大，滑过一整行需要的手指距离就越长，
 * 这里放大一点让滑动跟手（1.0 = 手指移动多少、歌词就移动多少）。
 */
private const val ARC_DRAG_SENSITIVITY = 2.5f

/**
 * 完全透明的点击拦截：吃掉点击但不做任何事、也不显示水波纹。
 * 用来隔开上下两层，避免点上层时穿透到下层（比如点操作栏跳到歌词）。
 */
fun Modifier.noRippleClickable(onClick: () -> Unit): Modifier = composed {
    clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClick,
    )
}

fun shareText(ctx: Context, text: String) {
    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    ctx.startActivity(Intent.createChooser(i, null))
}

// =====================================================================
// 主界面骨架
// =====================================================================

@Composable
fun MainScreen(vm: MainViewModel) {
    val go = LocalGo.current
    val listStates = listOf(
        rememberLazyListState(), rememberLazyListState(), rememberLazyListState(),
        rememberLazyListState(), rememberLazyListState()
    )
    val top = vm.stack.lastOrNull()
    // 26.11.74：横屏判定要提前到返回处理之前。
    val landscape = isLandscape()

    // 后注册的先响应：竖屏歌词页/队列页先回封面，再按一次才收起播放器。
    //
    // 26.11.74 修「横屏按系统返回退不出去」：横屏根本没有封面页，
    // playerPage 恒为 LYRICS/QUEUE，以前命中下面那条 → gotoPlayerPage(COVER)，
    // 播放器根层的 LaunchedEffect 又立刻把 COVER 纠正回 LYRICS，返回键
    // 看起来完全没反应，只能点界面上的按钮退出。现在横屏直接收起播放器。
    // 26.12.49：四个局部 handler 也过同一道 claimBack() 闸门。部分 ROM /
    // 预测式返回会把同一次物理返回连着分发两次，若不设闸，栈/播放器会
    // 一次退两层 —— 即用户看到的「重复」。A / B 两层用的是同一闸门，
    // 一次返回全局只消费一次，互不冲突（dispatcher 只会调最上面一个）。
    BackHandler(enabled = vm.showPlayer && (vm.playerPage == PLAYER_COVER || landscape)) {
        if (vm.claimBack()) {
            vm.showPlayer = false
            vm.hideLyricBar(false) // 下次进来控制区恢复可见
        }
    }
    BackHandler(enabled = !vm.showPlayer && (vm.stack.isNotEmpty() || vm.currentNmFullView != 0)) {
        // 26.12.23：先看当前详情页是否停在「查看所有歌曲/专辑」，
        // 是就退回概览；否则才 pop 页面
        if (vm.claimBack()) vm.popPage()
    }
    BackHandler(enabled = vm.showPlayer && vm.playerPage != PLAYER_COVER && !landscape) {
        if (vm.claimBack()) {
            vm.gotoPlayerPage(PLAYER_COVER)
            vm.hideLyricBar(false)
        }
    }
    // 后注册的先响应：MV 在栈顶时返回键关 MV，而不是关下面的播放页
    BackHandler(enabled = vm.stack.lastOrNull() is Screen.Video) {
        if (vm.claimBack()) vm.stack.removeAt(vm.stack.lastIndex)
    }

    // 横屏（含平板）：底栏挪到左侧竖排、迷你播放器挪到右侧竖排，
    // 中间留给内容 —— 竖屏那两条横栏在横屏下会把内容压得很扁
    // 横屏：状态栏隐藏了，左侧要留出挖孔/圆角的空间。
    // 这个间隔用「内边距」实现：交给左侧导航栏自己消化，让它的 surface
    // 背景一直铺到屏幕左边缘。以前加在最外层 Box 上（外间距），左边会露出
    // 一条 bg 纯黑的窄条，和导航栏明显有色差，很难看。
    val sideInset = if (landscape) statusBarHeightDp() else 0.dp

    // 26.11.84：edge-to-edge 下系统不再自动顶起内容，必须显式消费 IME inset，
    // 否则虚拟键盘弹出时聊天输入栏 / 搜索框 / 表单会被盖住（打字看不到字）。
    Box(Modifier.fillMaxSize().background(go.bg).imePadding()) {
        // weight 必须在 Row/Column 作用域里用，所以把内容块做成带 Modifier 的 lambda
        val contentBox: @Composable (Modifier) -> Unit = { mod ->
            Box(mod.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                    // 26.11.43：三 Tab 分发；主页内容原样不变，搜索/我的走新页。
                    // 进入二级页时不再组合主页长列表，避免整屏重组。
                    if (top == null) when (vm.tab3) {
                        TAB3_MINE -> MinePage(vm)
                        TAB3_SEARCH -> SearchPage(vm)
                        TAB3_PODCAST -> LibraryPage(vm)
                        TAB3_SOCIAL -> SocialPage(vm)
                        else -> HomeContent(vm, listStates)
                    }
                    AnimatedContent(
                        targetState = top,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            (fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 40 }) togetherWith fadeOut(tween(120))
                        },
                        label = "page",
                    ) { s ->
                        if (s != null) {
                            Box(
                                Modifier.fillMaxSize().background(go.bg)
                                    .pointerInput(Unit) { detectTapGestures { } }
                            ) {
                                when (s) {
                                    is Screen.Album -> AlbumPage(vm, s)
                                    is Screen.Artist -> ArtistPage(vm, s)
                                    is Screen.PlaylistPage -> PlaylistPage(vm, s)
                                    is Screen.NmSongs -> NmSongsPage(vm, s)
                                    is Screen.AlbumIntro, is Screen.ArtistIntro -> IntroPage(vm, s)
                                    // MV 不在这里画：它是全屏覆盖层，由最外层单独组合，
                                    // 否则会被后面组合的 FullPlayer 盖住
                                    is Screen.Video -> Spacer(Modifier.size(0.dp))
                                    is Screen.WebLink -> WebLinkPage(vm, s.url)
                                }
                            }
                        } else {
                            Spacer(Modifier.size(0.dp))
                        }
                    }
                }
            }
        }
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                NavRail3(vm, sideInset)
                contentBox(Modifier.weight(1f))
                MiniPlayerRail(vm)
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                contentBox(Modifier.weight(1f))
                MiniPlayer(vm)
                NavBar3(vm)
            }
        }

        // 以下弹层必须在最外层 Box 里组合，顺序上排在内容之后：
        // 它们靠「后组合的盖在上面」生效，缺了任何一段都会变成
        // 「点了没反应」—— 状态置了，但没有任何东西被画出来
        AnimatedVisibility(
            vm.showPlayer,
            enter = slideInVertically(tween(240)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(180)),
        ) { HigPlayerRoot(vm) }

        if (vm.showCast) CastSheet(vm) { vm.showCast = false }
        if (vm.showSettings) SettingsSheet(vm)
        if (vm.showNmLogin) NmLoginSheet(vm)
        if (vm.showHistory) HistorySheet(vm)
        if (vm.showDownloads) DownloadsSheet(vm)
        if (vm.showEq) EqSheet(vm)
    if (vm.showSurround) SurroundSheet(vm)
        if (vm.showRecorder) RecorderScreen(vm)
        if (vm.showRecHistory) RecorderHistoryScreen(vm)
        // 26.11.89：播放器三个弹层。放在分享选人之前组合，
        // 保证从「歌词 → 制作卡片 → 应用内分享」打开选人时选人弹层在最上层。
        if (vm.artistChoices != null) ArtistChooserSheet(vm)
        vm.creditsText?.let { CreditsSheet(vm, it) }
        if (vm.showLyricsSheet) LyricsSheet(vm)
        // 26.11.82：歌曲 / 专辑 / 歌单的「私聊分享」选人弹层（最外层，盖住播放器）
        if (vm.pendingShare != null) ShareTargetSheet(vm)
        // 26.11.96：下载先查询、再选音质。放在最外层，盖住播放器与所有二级页
        vm.downloadPick?.let { DownloadQualitySheet(vm, it) }
        vm.pickReq?.let { PickSheet(vm, it) }
        // 26.12.53：点进同名但信息不一致的歌单时，先问保留哪一份
        vm.playlistConflictReq?.let { PlaylistConflictSheet(vm, it) }

        // MV：放在所有内容之后组合，才在最上层。
        // 之前它在二级页的 AnimatedContent 里，而 FullPlayer 组合在它之后，
        // 于是播放页把 MV 整个盖住了 —— 点 MV 按钮看起来没反应。
        val video = vm.stack.lastOrNull() as? Screen.Video
        if (video != null) VideoScreen(vm, video)
    }
}

/** 横屏（含平板）判定 */
@Composable
fun isLandscape(): Boolean {
    val c = LocalConfiguration.current
    return c.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
}

/**
 * 系统状态栏高度。
 *
 * 横屏时状态栏被隐藏（见 MainActivity 的 StatusBarMode），各处的
 * statusBarsPadding 会变成 0 —— 内容会顶到屏幕最左边，而横屏时挖孔、
 * 圆角往往就在这一侧，图标会被压住。所以横屏下改成在左侧手动留出
 * 一条等宽的空白，等于「把顶部那条搬到了左边」。
 */
@Composable
fun statusBarHeightDp(): Dp {
    val res = LocalContext.current.resources
    val id = res.getIdentifier("status_bar_height", "dimen", "android")
    val px = if (id > 0) runCatching { res.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    return with(LocalDensity.current) { px.toDp() }
}

@Composable
fun NavRail(vm: MainViewModel, startInset: Dp = 0.dp) {
    val go = LocalGo.current
    // 顺序：歌曲 / 专辑 / 首页 / 歌手 / 歌单 —— 首页在正中间
    val tabs = listOf(
        TAB_SONGS to ("歌曲" to Icons.Outlined.MusicNote),
        TAB_ALBUMS to ("专辑" to Icons.Outlined.Album),
        TAB_HOME to ("首页" to Icons.Outlined.Home),
        TAB_ARTISTS to ("歌手" to Icons.Outlined.Person),
        TAB_PLAYLISTS to ("歌单" to Icons.Outlined.LibraryMusic),
    )
    val w = 76.dp
    Column(
        // 宽度把摄像头间隔也算进去，背景先铺满到屏幕最左侧（含挖孔列），
        // 再用 start padding 把按钮往右推 —— 内边距而非外间距，
        // 左侧就不会露出一条和导航栏不同色的纯黑窄条。
        Modifier.fillMaxHeight().width(w + startInset).background(go.surface)
            .padding(start = startInset)
            .navigationBarsPadding().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        tabs.forEach { (t, pair) ->
            val (label, icon) = pair
            val sel = vm.tab == t && vm.stack.isEmpty()
            Column(
                Modifier.fillMaxWidth().height(64.dp).clickable {
                    vm.stack.clear()
                    vm.chooseTab(t)
                    vm.query = ""
                },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    icon, label, tint = if (sel) go.primary else go.muted,
                    modifier = Modifier.size(22.dp),
                )
                VS(2)
                Txt(
                    label, 11,
                    weight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (sel) go.primary else go.muted,
                )
            }
        }
    }
}

/**
 * 横屏左侧导航栏：竖屏底栏的竖排版本，逻辑完全一样（切标签、清栈、清搜索词）。
 */
/**
 * 横屏右侧播放栏：竖屏底部迷你播放器的竖排版本。
 * 封面在上，歌名/歌手竖着排，下面是播放与播放列表，操作逻辑不变。
 */
@Composable
fun MiniPlayerRail(vm: MainViewModel) {
    val s = vm.currentSong
    val go = LocalGo.current
    val w = 150.dp
    Column(
        Modifier.fillMaxHeight().width(w).background(go.surface)
            // 整栏可点：点封面或歌名就进播放页。横屏下 FullPlayer 的 wide
            // 判定为 true，自动用横版双栏（左播放器 / 右旋转歌词）。
            // 栏内播放、播放列表按钮自带 clickable，优先响应，不会误打开播放页
            .clickable { if (vm.currentSong != null) vm.openPlayer() }
            .navigationBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (s == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Txt("未在播放", 12, color = go.muted, align = TextAlign.Center)
            }
            return@Column
        }
        Cover(s.coverUrl, Modifier.size(96.dp), 12.dp)
        VS(10)
        // 竖排：歌名在上、歌手在下，都居中，窄栏里不够宽就换行而不是截断
        Txt(s.title, 14, weight = FontWeight.Medium, align = TextAlign.Center, maxLines = 2)
        VS(4)
        Txt(s.artist, 11, color = go.muted, align = TextAlign.Center, maxLines = 2)
        VS(10)
        PIconBtn(
            if (vm.isPlaying) "pause" else "play",
            if (vm.isPlaying) "暂停" else "播放", size = PlayerIconSpec.Func, box = 44.dp,
        ) { vm.togglePlay() }
        PIconBtn("queue", "播放列表") {
            vm.gotoPlayerPage(PLAYER_QUEUE)
            vm.showPlayer = true
        }
    }
}

@Composable
fun NavBar(vm: MainViewModel) {
    val go = LocalGo.current
    // 顺序：歌曲 / 专辑 / 首页 / 歌手 / 歌单 —— 首页在正中间
    val tabs = listOf(
        TAB_SONGS to ("歌曲" to Icons.Outlined.MusicNote),
        TAB_ALBUMS to ("专辑" to Icons.Outlined.Album),
        TAB_HOME to ("首页" to Icons.Outlined.Home),
        TAB_ARTISTS to ("歌手" to Icons.Outlined.Person),
        TAB_PLAYLISTS to ("歌单" to Icons.Outlined.LibraryMusic),
    )
    Column(Modifier.background(go.surface).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp)) {
            tabs.forEach { (t, pair) ->
                val (label, icon) = pair
                val sel = vm.tab == t && vm.stack.isEmpty()
                Column(
                    Modifier.weight(1f).fillMaxHeight().clickable {
                        vm.stack.clear()
                        vm.chooseTab(t)
                        vm.query = ""
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(icon, label, tint = if (sel) go.primary else go.muted, modifier = Modifier.size(22.dp))
                    Txt(label, 11, weight = if (sel) FontWeight.SemiBold else FontWeight.Normal, color = if (sel) go.primary else go.muted)
                }
            }
        }
    }
}

@Composable
fun MiniPlayer(vm: MainViewModel) {
    val s = vm.currentSong ?: return
    val go = LocalGo.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            .height(64.dp).clip(RoundedCornerShape(16.dp)).background(go.surfaceHi)
            .clickable { vm.openPlayer() }.padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(s.coverUrl, Modifier.size(40.dp), 8.dp)
        HS(12)
        Column(Modifier.weight(1f)) {
            Txt(s.title, 15, weight = FontWeight.Medium, maxLines = 1)
            Txt(s.artist, 12, color = go.muted, maxLines = 1)
        }
        PIconBtn(
            if (vm.isPlaying) "pause" else "play",
            if (vm.isPlaying) "暂停" else "播放", size = PlayerIconSpec.Func, box = 44.dp,
        ) { vm.togglePlay() }
        PIconBtn("queue", "播放列表") {
            vm.gotoPlayerPage(PLAYER_QUEUE)
            vm.showPlayer = true
        }
    }
}

// =====================================================================
// 主页四个标签
// =====================================================================

@Composable
fun HomeContent(vm: MainViewModel, listStates: List<LazyListState>) {
    val go = LocalGo.current
    val titles = listOf("歌曲", "专辑", "首页", "歌手", "歌单")
    val hints = listOf("搜索歌名或歌手", "搜索专辑名或歌手", "搜索歌名或歌手", "搜索歌手", "搜索歌单")
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            // 搜索栏放在标题和设置中间（同一行），省掉它单独占的一整行
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 首页不显示搜索栏：首页内容都是推荐位，不需要搜索
                if (vm.tab == TAB_HOME) {
                    HigPageTitle(titles[vm.tab], go, Modifier.weight(1f))
                } else {
                    // weight 必须写成具名参数：Txt 的第 3 个位置是 modifier，
                    // 直接传 FontWeight 会被当成 modifier 而报类型不符
                    HigPageTitle(titles[vm.tab], go)
                    HS(12)
                    SearchField(
                        vm.query, { vm.query = it }, hints[vm.tab],
                        Modifier.weight(1f),
                        onSearch = { vm.searchNetease(vm.query.trim()) },
                    )
                }
                HS(4)
                HigSettingsButton(vm, go)
            }
            VS(8)
            if (vm.offline) OfflineBar(vm)
            DownloadBar(vm)
        }
        when {
            vm.loading && vm.songs.isEmpty() ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = go.primary)
                }
            vm.error != null && vm.songs.isEmpty() ->
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        Icons.Outlined.CloudOff, null, tint = go.muted,
                        modifier = Modifier.size(40.dp),
                    )
                    VS(12)
                    Txt("${vm.error}", 14, color = go.muted, align = TextAlign.Center)
                    VS(8)
                    if (vm.downloads.isEmpty()) {
                        VS(12)
                    }
                    GoButton("刷新重试", primary = true) { vm.refreshOffline() }
                }
            // 26.11.97：离线时首页列全部已下载歌曲、歌单页列全部歌单；
            // 其余标签统一显示「刷新离开离线模式」，不发任何网络请求。
            vm.offline && vm.tab != TAB_HOME && vm.tab != TAB_PLAYLISTS ->
                OfflineRefreshHint(vm)
            else -> when (vm.tab) {
                TAB_SONGS -> SongsTab(vm, listStates[0])
                TAB_ALBUMS -> AlbumsTab(vm, listStates[1])
                TAB_HOME -> HomeTab(vm)
                TAB_ARTISTS -> ArtistsTab(vm)
                else -> PlaylistsTab(vm, listStates[3])
            }
        }
    }
}

@Composable
fun DownloadBar(vm: MainViewModel) {
    val d = vm.dlStatus ?: return
    val go = LocalGo.current
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Download, null, tint = go.primary, modifier = Modifier.size(18.dp))
            HS(8)
            Txt(
                "正在下载 ${d.index}/${d.total} · ${d.title}", 13,
                Modifier.weight(1f), color = go.muted, maxLines = 1,
            )
            Txt(Noti.speed(d.bps).ifBlank { "准备中" }, 13, color = go.primary, tnum = true)
        }
        VS(6)
        if (d.percent >= 0) {
            LinearProgressIndicator(
                progress = d.percent / 100f,
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = go.primary,
                trackColor = go.surfaceHi,
            )
            VS(4)
            Txt(
                "${Noti.size(d.done)} / ${Noti.size(d.size)} · ${d.percent}%",
                12, color = go.muted, tnum = true,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = go.primary,
                trackColor = go.surfaceHi,
            )
            VS(4)
            Txt("${Noti.size(d.done)} 已下载", 12, color = go.muted, tnum = true)
        }
        VS(8)
    }
}

@Composable
fun OfflineBar(vm: MainViewModel) {
    val go = LocalGo.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(go.surfaceHi)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.CloudOff, null, tint = go.primary, modifier = Modifier.size(20.dp))
        HS(8)
        Txt("离线模式 · 已下载 ${vm.downloads.size} 首", 13, Modifier.weight(1f), color = go.muted)
        GoButton("刷新", primary = true) { vm.refreshOffline() }
    }
    VS(8)
}

/**
 * 26.11.97：离线模式下除「首页 / 歌单」以外的页面。
 * 明确告诉用户能看什么，并把退出离线模式的唯一动作放在「刷新」上：
 * 网络恢复后点它（或系统网络回调自动）就重新组装曲库、恢复在线内容。
 */
@Composable
fun OfflineRefreshHint(vm: MainViewModel) {
    val go = LocalGo.current
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.CloudOff, null, tint = go.muted, modifier = Modifier.size(44.dp))
        VS(14)
        VS(8)
        VS(8)
        VS(18)
        GoButton("刷新并重新检测网络", primary = true) { vm.refreshOffline() }
    }
}

/**
 * 首页。
 *
 * 顺序：历史记录置顶，其后依次是每日推荐、新歌速递、热门歌手、最新专辑、热搜歌曲。
 * 离线模式：只展示已下载的歌曲。
 */
@Composable
fun HomeTab(vm: MainViewModel) {
    val go = LocalGo.current
    // 只在第一次进入首页时加载，换回首页直接用缓存
    LaunchedEffect(vm.nmReady, vm.offline) { vm.loadHome() }
    val rec = vm.homeRecommend
    val news = vm.homeNewSongs
    val hots = vm.homeHotWords
    val artists = vm.homeTopArtists
    val albums = vm.homeNewAlbums
    val tops = vm.homeTops
    val his = vm.historySongs
    // 26.11.87：首页六个新增推荐位
    val dailyPlaylists = vm.homeRecommendPlaylists
    val topPlaylists = vm.homeTopPlaylists
    val hqPlaylists = vm.homeHqPlaylists
    val recMv = vm.homeRecommendMv
    val firstMv = vm.homeFirstMv
    // 离线：没有推荐位，直接列出已下载
    if (vm.offline) {
        val dl = vm.homeDownloaded
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item { HomeHeader("已下载（${dl.size}）") }
            if (dl.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                    }
                }
            } else {
                items(dl, key = { it.ssid }) { s ->
                    SongRow(
                        s, s.ssid == vm.curSsid, vm.isPlaying,
                        downloaded = true,
                        downloading = false,
                        onClick = { vm.playSongs(dl, dl.indexOf(s)) },
                        onAdd = { vm.pick(listOf(s.ssid), s.title, s.coverUrl) },
                        onDownload = null,
                    )
                }
            }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        // 26.11.101：首页「关注」板块 —— 关注歌手新歌
        if (vm.homeFollowSongs.isNotEmpty()) {
            item {
                Column(Modifier.fillMaxWidth()) {
                    HomeHeader("关注歌手新歌", "播放全部") { vm.playSongs(vm.homeFollowSongs, 0) }
                    HomeSongRow(vm.homeFollowSongs.take(20), vm)
                }
            }
        }
        // 历史记录始终置顶
        if (his.isNotEmpty()) {
            item {
                Column(Modifier.fillMaxWidth()) {
                    HomeHeader("历史记录", "全部") { vm.showHistory = true }
                    HomeSongRow(his.take(20), vm)
                }
            }
        }
        if (!vm.nmReady) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    VS(4)
                    VS(10)
                    GoButton("去设置", primary = true) { vm.showSettings = true }
                }
            }
        }
        if (vm.homeLoading) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        color = go.primary, modifier = Modifier.size(16.dp), strokeWidth = 2.dp,
                    )
                    HS(8)
                    Txt("正在加载首页", 12, color = go.muted)
                }
            }
        }
        if (rec.isNotEmpty()) {
            item {
                Column(Modifier.fillMaxWidth()) {
                    HomeHeader("每日推荐", "播放全部") { vm.playSongs(rec, 0) }
                    HomeSongRow(rec.take(20), vm)
                }
            }
        }
        if (news.isNotEmpty()) {
            item { NewSongSection(vm, news) }
        }
        if (tops.isNotEmpty()) {
            item {
                Column(Modifier.fillMaxWidth()) {
                    HomeHeader("榜单")
                    HomeTopRow(vm, tops.take(12))
                }
            }
        }
        if (artists.isNotEmpty()) {
            item {
                Column(Modifier.fillMaxWidth()) {
                    HomeHeader("热门歌手")
                    HomeArtistRow(vm, artists.take(20))
                }
            }
        }
        if (albums.isNotEmpty()) {
            item {
                Column(Modifier.fillMaxWidth()) {
                    HomeHeader("最新专辑")
                    HomeAlbumRow(vm, albums.take(20))
                }
            }
        }
        if (dailyPlaylists.isNotEmpty()) {
            item { HomeFeedSection(vm, "每日推荐歌单", dailyPlaylists) }
        }
        if (topPlaylists.isNotEmpty()) {
            item { HomeFeedSection(vm, "网友精选碟", topPlaylists) }
        }
        if (hqPlaylists.isNotEmpty()) {
            item { HomeFeedSection(vm, "精品歌单", hqPlaylists) }
        }
        if (recMv.isNotEmpty()) {
            item { HomeFeedSection(vm, "推荐 MV", recMv) }
        }
        if (firstMv.isNotEmpty()) {
            item { HomeFeedSection(vm, "最新 MV", firstMv) }
        }
        if (hots.isNotEmpty()) {
            item { HotSection(vm, hots) }
        }
    }
}

/** 横向歌手卡片行 */
@Composable
private fun HomeArtistRow(vm: MainViewModel, list: List<Group>) {
    val go = LocalGo.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(list, key = { "nm${it.nmId}" }) { g ->
            Column(Modifier.width(126.dp).clickable { vm.openNmGroup(g) }) {
                Cover(g.cover, Modifier.fillMaxWidth().aspectRatio(1f), 8.dp, circle = true, hd = true)
                VS(6)
                Txt(titleWithSource(g.title, g.source), 12, maxLines = 1)
                Txt(g.subtitle, 11, color = go.muted, maxLines = 1)
            }
        }
    }
    VS(14)
}

/** 26.11.87：首页推荐位统一行；歌单点开详情页，MV 点开取地址播放 */
@Composable
private fun HomeFeedSection(vm: MainViewModel, title: String, list: List<Group>) {
    val go = LocalGo.current
    Column(Modifier.fillMaxWidth()) {
        HomeHeader(title)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(list.take(20), key = { "feed${title}${it.nmId}" }) { g ->
                Column(
                    Modifier.width(126.dp).clickable {
                        if (g.nmKind == "mv") vm.openHomeMv(g) else vm.openNmGroup(g)
                    },
                ) {
                    Cover(g.cover, Modifier.fillMaxWidth().aspectRatio(1f), 12.dp, hd = true)
                    VS(6)
                    Txt(g.title, 12, maxLines = 1)
                    Txt(g.subtitle.ifBlank { if (g.nmKind == "mv") "MV" else "歌单" }, 11, color = go.muted, maxLines = 1)
                }
            }
        }
        VS(14)
    }
}

/** 横向专辑卡片行 */
@Composable
private fun HomeAlbumRow(vm: MainViewModel, list: List<Group>) {
    val go = LocalGo.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(list, key = { "nm${it.nmId}" }) { g ->
            Column(Modifier.width(126.dp).clickable { vm.openNmGroup(g) }) {
                Cover(g.cover, Modifier.fillMaxWidth().aspectRatio(1f), 12.dp, hd = true)
                VS(6)
                Txt(titleWithSource(g.title, g.source), 12, maxLines = 1)
                Txt(g.subtitle, 11, color = go.muted, maxLines = 1)
            }
        }
    }
    VS(14)
}

/** 横向榜单卡片行 */
@Composable
private fun HomeTopRow(vm: MainViewModel, list: List<Group>) {
    val go = LocalGo.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(list, key = { "top${it.nmId}" }) { g ->
            Column(Modifier.width(126.dp).clickable { vm.openNmGroup(g) }) {
                Cover(g.cover, Modifier.fillMaxWidth().aspectRatio(1f), 12.dp, hd = true)
                VS(6)
                Txt(titleWithSource(g.title, g.source), 12, maxLines = 1)
                Txt(g.subtitle, 11, color = go.muted, maxLines = 1)
            }
        }
    }
    VS(14)
}

/** 首页区块标题：左边标题，右边可选的操作文字 */
@Composable
private fun HomeHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    val go = LocalGo.current
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(title, 15, Modifier.weight(1f), FontWeight.SemiBold)
        if (action != null) {
            Txt(action, 12, Modifier.clickable(onClick = onAction), color = go.primary)
            HS(12)
        }
    }
}

/** 横向歌曲卡片行，与历史栏排版一致 */
@Composable
private fun HomeSongRow(list: List<Song>, vm: MainViewModel) {
    val go = LocalGo.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(list, key = { it.ssid }) { s ->
            Column(Modifier.width(126.dp).clickable { vm.playSongs(list, list.indexOf(s)) }) {
                CoverWithSource(s.coverUrl, Modifier.fillMaxWidth().aspectRatio(1f), 12.dp, source = s.source)
                VS(6)
                Txt(titleWithSource(s.title, s.source), 12, maxLines = 1)
                Txt(s.artist, 11, color = go.muted, maxLines = 1)
            }
        }
    }
    VS(14)
}

/** 新歌速递：只展示「全部」，不提供地区切换 */
@Composable
private fun NewSongSection(vm: MainViewModel, list: List<Song>) {
    Column(Modifier.fillMaxWidth()) {
        HomeHeader("新歌速递")
        HomeSongRow(list.take(20), vm)
    }
}

/** 热搜歌曲：点一下填入搜索框并回到歌曲页 */
@Composable
private fun HotSection(vm: MainViewModel, words: List<String>) {
    val go = LocalGo.current
    Column(Modifier.fillMaxWidth()) {
        HomeHeader("热搜歌曲")
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            words.take(20).forEach { w ->
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(go.surfaceHi)
                        .clickable { vm.searchHotWord(w) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) { Txt(w, 12, color = go.on) }
            }
        }
        VS(14)
    }
}


/**
 * 首次搜索的大加载动画：盖住整个列表区，直到第一页结果回来才显示内容。
 * 只在没有结果时显示，避免翻页时又盖一次。
 */
@Composable
private fun FirstSearchLoading(vm: MainViewModel, text: String = "正在搜索网易云曲库") {
    val go = LocalGo.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = go.primary,
                modifier = Modifier.size(48.dp),
                strokeWidth = 4.dp,
            )
            VS(16)
            Txt(text, 14, color = go.muted)
        }
    }
}

/**
 * 触底加载下一页。
 *
 * 之前把监听放在列表里的 item 中，那个 item 一滚出屏幕就会被回收、协程被取消，
 * 导致「滑到底不加载下一页」。现在放到列表外面，常驻监听可见范围。
 */
@Composable
private fun ReachEndEffect(
    hasMore: Boolean,
    lastVisibleIndex: () -> Int?,
    totalCount: () -> Int,
    onReachEnd: () -> Unit,
) {
    if (!hasMore) return
    LaunchedEffect(hasMore) {
        snapshotFlow {
            val last = lastVisibleIndex()
            val total = totalCount()
            if (last != null && total > 0) last >= total - 3 else false
        }.collect { atEnd -> if (atEnd) onReachEnd() }
    }
}

/** 列表底部「正在加载更多」占位 */
@Composable
private fun LoadingMoreRow(text: String = "正在加载更多") {
    val go = LocalGo.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(color = go.primary, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        HS(8)
        Txt(text, 12, color = go.muted)
    }
}

@Composable
fun SongsTab(vm: MainViewModel, state: LazyListState) {
    val q = vm.query.trim()
    val ranked = vm.rankedSongs
    val local = remember(ranked, q) {
        if (q.isEmpty()) ranked
        else ranked.filter {
            localMatch(it.title, q) || localMatch(it.artist, q) ||
                localMatch(it.album, q)
        }
    }
    // 两套曲库不合并（不去重），按规则交错展示
    val list = remember(local, vm.nmSongs) { vm.mix(local, vm.nmSongs) }
    // tab 也作为 key：切标签进页面时必定重新发起搜索
    LaunchedEffect(vm.tab, q, vm.nmReady, vm.offline) {
        NmLog.note("界面触发搜索 tab=${vm.tab} q=$q")
        vm.searchNetease(q)
    }
    // 第一次搜索完成前，用大加载动画盖住，不先显示结果
    if (vm.nmSearching && vm.nmSongs.isEmpty()) {
        FirstSearchLoading(vm)
        return
    }
    // 触底监听放在列表外，常驻生效
    ReachEndEffect(
        hasMore = vm.nmHasMore && !vm.nmLoadingMore,
        lastVisibleIndex = { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index },
        totalCount = { state.layoutInfo.totalItemsCount },
        onReachEnd = { vm.loadMoreNetease(0) },
    )
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 8.dp)) {
        // 历史只在首页展示，歌曲页不再显示历史栏
        if (vm.nmSearching) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        color = LocalGo.current.primary,
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    HS(8)
                    Txt("正在搜索网易云曲库", 12, color = LocalGo.current.muted)
                }
            }
        }
        itemsIndexed(list, key = { i, s -> "${s.ssid}#$i" }, contentType = { _, _ -> "song" }) { i, s ->
            SongRow(
                s, s.ssid == vm.curSsid, vm.isPlaying,
                downloaded = vm.isDownloaded(s.ssid),
                downloading = s.ssid in vm.downloading,
                onClick = { vm.playSongs(list, i) },
                onAdd = { vm.pick(listOf(s.ssid), s.title, s.coverUrl) },
                onDownload = { vm.download(listOf(s)) },
                        onQueue = { vm.addToQueue(s) },
            )
        }
        // 加载中占位放最后，跟着列表一起滚到底部
        if (vm.nmHasMore) item { LoadingMoreRow() }
    }
}


/** 歌曲栏顶部：最近播放（本地与网易云都记录） */
@Composable
fun HistoryRow(vm: MainViewModel) {
    val go = LocalGo.current
    val list = vm.historySongs
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt("历史", 15, Modifier.weight(1f), FontWeight.SemiBold)
            Txt("全部", 12, Modifier.clickable { vm.showHistory = true }, color = go.primary)
            HS(12)
            Txt("清空", 12, Modifier.clickable { vm.clearHistory() }, color = go.muted)
            HS(12)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list.take(20), key = { it.ssid }) { s ->
                Column(
                    Modifier.width(126.dp).clickable { vm.playSongs(list, list.indexOf(s)) },
                ) {
                    CoverWithSource(s.coverUrl, Modifier.fillMaxWidth().aspectRatio(1f), 12.dp, source = s.source)
                    VS(6)
                    Txt(titleWithSource(s.title, s.source), 12, maxLines = 1)
                    Txt(s.artist, 11, color = go.muted, maxLines = 1)
                }
            }
        }
        VS(10)
    }
}

@Composable
fun AlbumsTab(vm: MainViewModel, state: LazyListState) {
    val q = vm.query.trim()
    val local = remember(vm.albumGroupList, q) {
        vm.albumGroupList.filter {
            q.isEmpty() || localMatch(it.title, q) || localMatch(it.artist, q)
        }
    }
    // 去重：同名专辑可能属于不同歌手，key 必须唯一，否则 Lazy 会因重复 key 崩溃
    val groups = remember(local, vm.nmAlbums) {
        vm.mix(local, vm.nmAlbums)
            .distinctBy { if (it.nmId > 0) "nm" + it.nmId else "loc" + it.title + "|" + it.artist }
    }
    // tab 也作为 key：切标签进页面时必定重新发起搜索
    LaunchedEffect(vm.tab, q, vm.nmReady, vm.offline) {
        NmLog.note("界面触发搜索 tab=" + vm.tab + " q=$q")
        vm.searchNetease(q)
    }
    // 第一次搜索完成前用大加载动画，不先显示结果
    if (vm.nmSearching && vm.nmAlbums.isEmpty()) {
        FirstSearchLoading(vm, "正在搜索网易云专辑")
        return
    }
    ReachEndEffect(
        hasMore = vm.nmAlbumsHasMore && !vm.nmLoadingMore,
        lastVisibleIndex = { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index },
        totalCount = { state.layoutInfo.totalItemsCount },
        onReachEnd = { vm.loadMoreNetease(1) },
    )
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 8.dp)) {
        itemsIndexed(
            groups,
            key = { i, g -> if (g.nmId > 0) "nm" + g.nmId + "#" + i else "loc" + g.title + "|" + g.artist + "#" + i },
            contentType = { _, _ -> "album" },
        ) { _, g ->
            GroupRow(
                g.title, g.subtitle, g.cover,
                source = g.source,
                onClick = {
                    if (g.source == SRC_NETEASE) vm.openNmGroup(g)
                    else vm.stack.add(Screen.Album(g.artist, g.album))
                },
                onAdd = if (g.songs.isEmpty()) null else {
                    { vm.pick(g.songs.map { it.ssid }, g.title, g.cover) }
                },
            )
        }
        if (vm.nmAlbumsHasMore) item { LoadingMoreRow("正在加载更多专辑") }
    }
}


@Composable
fun ArtistsTab(vm: MainViewModel) {
    val q = vm.query.trim()
    val local = remember(vm.artistGroupList, q) {
        vm.artistGroupList.filter { q.isEmpty() || localMatch(it.title, q) }
    }
    // 去重：key 必须唯一，否则 Lazy 会因重复 key 崩溃
    val groups = remember(local, vm.nmArtists) {
        vm.mix(local, vm.nmArtists).distinctBy { if (it.nmId > 0) "nm" + it.nmId else "loc" + it.title }
    }
    // tab 也作为 key：切标签进页面时必定重新发起搜索
    LaunchedEffect(vm.tab, q, vm.nmReady, vm.offline) {
        NmLog.note("界面触发搜索 tab=" + vm.tab + " q=$q")
        vm.searchNetease(q)
    }
    // 第一次搜索完成前用大加载动画，不先显示结果
    if (vm.nmSearching && vm.nmArtists.isEmpty()) {
        FirstSearchLoading(vm, "正在搜索网易云歌手")
        return
    }
    val gridState = rememberLazyGridState()
    ReachEndEffect(
        hasMore = vm.nmArtistsHasMore && !vm.nmLoadingMore,
        lastVisibleIndex = { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index },
        totalCount = { gridState.layoutInfo.totalItemsCount },
        onReachEnd = { vm.loadMoreNetease(2) },
    )
    val cols = if (LocalConfiguration.current.screenWidthDp >= 768) 4 else 2
    LazyVerticalGrid(
        GridCells.Fixed(cols),
        Modifier.fillMaxSize(),
        state = gridState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(
            groups,
            key = { g -> if (g.nmId > 0) "nm" + g.nmId else "loc" + g.title },
            contentType = { "artist" },
        ) { g ->
            GroupCard(
                g.title, g.subtitle, g.cover,
                source = g.source,
                onClick = {
                    if (g.source == SRC_NETEASE) vm.openNmGroup(g)
                    else vm.stack.add(Screen.Artist(g.artist))
                },
                onAdd = { vm.pick(g.songs.map { it.ssid }, g.title, g.cover) },
            )
        }
    }
}


@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    val go = LocalGo.current
    var t by remember { mutableStateOf(initial) }
    GoSheet(onDismiss, title) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Txt("歌单名称", 13, color = go.muted)
            VS(8)
            SearchField(t, { t = it }, "歌单名称", showIcon = false)
            VS(20)
            Row(verticalAlignment = Alignment.CenterVertically) {
                GoButton("确定", primary = true) { if (t.isNotBlank()) onOk(t.trim()) }
                HS(12)
                GoButton("取消") { onDismiss() }
            }
        }
    }
}

@Composable
fun PlaylistsTab(vm: MainViewModel, state: LazyListState) {
    val go = LocalGo.current
    val q = vm.query.trim()
    val list = vm.playlists.filter { q.isEmpty() || it.name.contains(q, true) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Playlist?>(null) }
    var deleting by remember { mutableStateOf<Playlist?>(null) }
    // 歌单导入 / 导出放在歌单总览页，合并成两个按钮
    var importing by remember { mutableStateOf(false) }
    // 导出支持一次选多个歌单；null = 弹层未打开
    var exporting by remember { mutableStateOf(false) }
    var exportPicked by remember { mutableStateOf(setOf<String>()) }
    // 26.12.54：批量管理（多选清理重复「云」歌单）
    var batchDeleteAsk by remember { mutableStateOf(false) }
    // 批量模式下系统返回先退出多选，不直接退页；与 26.12.50 共用单次返回闸门
    BackHandler(enabled = vm.plManageMode) {
        if (vm.claimBack()) vm.togglePlManageMode(false)
    }

    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 8.dp)) {
        item {
            // 横向可滚动：按钮多的时候宁可滚动，也不要把「同步网易云」挤没了
            // （之前固定排布，宽度不够时按钮被压缩，同步按钮直接看不见）
            Row(
                Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GoButton("新建歌单", icon = Icons.Outlined.Add) { creating = true }
                Spacer(Modifier.width(8.dp))
                GoButton("导入", icon = Icons.AutoMirrored.Outlined.PlaylistAdd) { importing = true }
                Spacer(Modifier.width(8.dp))
                GoButton("导出", icon = Icons.Outlined.Share) {
                    exportPicked = emptySet()
                    exporting = true
                }
                Spacer(Modifier.width(8.dp))
                GoButton("强制全部同步", icon = Icons.Outlined.Refresh) { vm.syncNmPlaylists(force = true) }
                Spacer(Modifier.width(8.dp))
                GoButton(
                    if (vm.plManageMode) "退出批量" else "批量管理",
                    icon = if (vm.plManageMode) Icons.Outlined.Close else Icons.Outlined.Edit,
                ) { vm.togglePlManageMode(!vm.plManageMode) }
            }
        }
        // 批量操作条：勾选数 / 全选 / 反选 / 导出 / 删除
        if (vm.plManageMode) {
            item {
                Row(
                    Modifier
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Txt("已选 ${vm.plChecked.size} / ${vm.playlists.size}", 13, color = go.muted)
                    HS(10)
                    GoButton("全选") { vm.checkAllPlaylists() }
                    HS(6)
                    GoButton("反选") { vm.invertPlSelection() }
                    HS(6)
                    GoButton("导出所选") {
                        exportPicked = vm.plChecked
                        exporting = true
                    }
                    HS(6)
                    GoButton("删除所选", primary = true) {
                        if (vm.plChecked.isEmpty()) vm.toast("还没有勾选歌单")
                        else batchDeleteAsk = true
                    }
                }
            }
        }
        itemsIndexed(list, key = { _, p -> p.id }, contentType = { _, _ -> "playlist" }) { _, p ->
            val songs = remember(p.songs, vm.songs) { vm.songsByIds(p.songs) }
            var menu by remember { mutableStateOf(false) }
            val ctx = LocalContext.current
            // 26.11.66：换封面走 multipart 上传云端，本地先显示选中的图
            val coverPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.GetContent()
            ) { uri: Uri? ->
                if (uri == null) return@rememberLauncherForActivityResult
                val bytes = runCatching {
                    ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
                vm.setPlaylistCover(p.id, uri.toString(), bytes)
            }
            // list 可能被搜索词过滤，排序要用真实索引
            val realIdx = vm.playlists.indexOfFirst { it.id == p.id }
            GroupRow(
                p.name,
                // 26.11.70：收藏 / 订阅歌单在本地标出来，避免和自建歌单混淆
                "${songs.size} 首${if (p.cloudReadOnly) " · 云端收藏" else ""}",
                p.cover ?: songs.firstNotNullOfOrNull { it.coverUrl },
                onClick = {
                    if (vm.plManageMode) vm.togglePlChecked(p.id) else vm.openPlaylist(p.id)
                },
                onAdd = null,
                trailing = {
                    if (vm.plManageMode) {
                        val sel = p.id in vm.plChecked
                        Box(
                            Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                                .background(if (sel) go.primary else go.surfaceHi),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (sel) Box(
                                Modifier.size(10.dp).clip(RoundedCornerShape(3.dp))
                                    .background(Color(0xFF1A1A1A)),
                            )
                        }
                    } else Box {
                        IconBtn(Icons.Outlined.MoreVert, "更多操作") { menu = true }
                        DropdownMenu(menu, { menu = false }, Modifier.background(go.surface)) {
                            DropdownMenuItem(text = { Text(S("重命名"), color = go.on) }, onClick = { menu = false; renaming = p })
                            if (realIdx > 0) {
                                DropdownMenuItem(text = { Text(S("上移"), color = go.on) }, onClick = {
                                    menu = false; vm.movePlaylist(p.id, realIdx, realIdx - 1)
                                })
                            }
                            if (realIdx >= 0 && realIdx < vm.playlists.size - 1) {
                                DropdownMenuItem(text = { Text(S("下移"), color = go.on) }, onClick = {
                                    menu = false; vm.movePlaylist(p.id, realIdx, realIdx + 1)
                                })
                            }
                            DropdownMenuItem(text = { Text(S("更换封面"), color = go.on) }, onClick = {
                                menu = false; coverPicker.launch("image/*")
                            })
                            if (vm.hasPlaylistCoverBackup(p.id)) {
                                DropdownMenuItem(text = { Text(S("复原封面"), color = go.on) }, onClick = {
                                    menu = false; vm.restorePlaylistCover(p.id)
                                })
                            }
                            DropdownMenuItem(text = { Text(S("删除"), color = go.on) }, onClick = { menu = false; deleting = p })
                        }
                    }
                },
            )
        }
    }
    if (creating) NameDialog("新建歌单", "", { creating = false }) { vm.createPlaylist(it); creating = false }
    renaming?.let { p ->
        NameDialog("重命名歌单", p.name, { renaming = null }) { vm.renamePlaylist(p.id, it); renaming = null }
    }
    deleting?.let { p ->
        ConfirmDialog("删除歌单“${p.name}”？", { deleting = null }) { vm.deletePlaylist(p.id); deleting = null }
    }
    // 导入：粘贴还原字符
    if (importing) ImportPlaylistDialog(vm) { importing = false }
    // 导出：选歌单（可多选）后复制还原字符
    if (exporting) {
        ExportPlaylistSheet(vm, exportPicked, { exporting = false }) { exportPicked = it }
    }
    // 26.12.54：批量删除，区分「仅本地移除」与「连云端一起删」
    if (batchDeleteAsk) {
        BatchDeleteSheet(vm, vm.plChecked.size) { batchDeleteAsk = false }
    }
}

/**
 * 26.12.54：批量删除确认。
 *
 * 「仅本地移除」专门用来清理同步异常产生的一堆重复「云」歌单：本地一次清掉，
 * 云端原歌单保留、也不会再被同步拉回来；「同步删除云端」与逐张删除等价。
 */
@Composable
fun BatchDeleteSheet(vm: MainViewModel, count: Int, onDismiss: () -> Unit) {
    val go = LocalGo.current
    GoSheet(onDismiss, "批量删除歌单") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp)) {
            Txt("已选中 $count 个歌单", 17, weight = FontWeight.SemiBold)
            VS(10)
            Txt(
                "仅本地移除：云端歌单保留，但会屏蔽不再同步拉回，适合清理重复的「云」歌单。",
                13, color = go.muted,
            )
            VS(8)
            Txt("同步删除云端：本地与网易云对应歌单一起删除，失败会自动重试。", 13, color = go.muted)
            VS(20)
            GoButton("同步删除云端", primary = true) {
                vm.batchDeletePlaylists(false)
                onDismiss()
            }
            VS(10)
            GoButton("仅本地移除") {
                vm.batchDeletePlaylists(true)
                onDismiss()
            }
            VS(10)
            GoButton("取消") { onDismiss() }
        }
    }
}

/**
 * 导入歌单：粘贴还原字符。
 * 与已有歌单重名时会自动改名，不会覆盖原有歌单。
 */
@Composable
fun ImportPlaylistDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    val go = LocalGo.current
    var t by remember { mutableStateOf("") }
    GoSheet(onDismiss, "导入歌单") {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            VS(8)
            SearchField(t, { t = it }, "还原字符", showIcon = false)
            VS(6)
            VS(20)
            Row(verticalAlignment = Alignment.CenterVertically) {
                GoButton("导入", primary = true) {
                    if (t.isNotBlank()) vm.importPlaylist(t)
                    onDismiss()
                }
                HS(12)
                GoButton("取消") { onDismiss() }
            }
        }
    }
}

/**
 * 导出歌单：选一个歌单后生成还原字符，可复制。
 * [picked] 为空表示还没选，先列出歌单。
 */
@Composable
fun ExportPlaylistSheet(
    vm: MainViewModel,
    picked: Set<String>,
    onDismiss: () -> Unit,
    onPick: (Set<String>) -> Unit,
) {
    val go = LocalGo.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // 已确认生成时才算还原字符；未确认前只显示选了几个
    var confirmed by remember { mutableStateOf(false) }
    val text = remember(confirmed, picked) {
        if (!confirmed || picked.isEmpty()) null else vm.exportPlaylists(picked.toList())
    }
    GoSheet(onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            HigSectionTitle("导出歌单", go)
            VS(4)
            VS(12)
            if (vm.playlists.isEmpty()) {
            } else {
                vm.playlists.forEach { p ->
                    val sel = p.id in picked
                    Row(
                        Modifier.fillMaxWidth().height(56.dp)
                            .clickable {
                                confirmed = false
                                onPick(if (sel) picked - p.id else picked + p.id)
                            }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // 勾选框
                        Box(
                            Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                                .background(if (sel) go.primary else go.surfaceHi),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (sel) {
                                // 勾选标记：用小方块，不依赖额外图标
                                Box(
                                    Modifier.size(10.dp).clip(RoundedCornerShape(3.dp))
                                        .background(Color(0xFF1A1A1A)),
                                )
                            }
                        }
                        HS(12)
                        Column(Modifier.weight(1f)) {
                            Txt(p.name, 15, weight = FontWeight.Medium, maxLines = 1)
                            Txt("${p.songs.size} 首", 12, color = go.muted, maxLines = 1)
                        }
                    }
                }
            }
            VS(12)
            if (picked.isEmpty()) {
            } else if (text == null) {
                GoButton("生成还原字符（已选 ${picked.size} 个）", primary = true) { confirmed = true }
            } else {
                Box(
                    Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(12.dp)).background(go.surfaceHi).padding(10.dp),
                ) { Txt(text, 11, color = go.on) }
                VS(12)
                GoButton("复制还原字符", primary = true) {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("歌单还原字符", text))
                    vm.toast("已复制 ${picked.size} 个歌单的还原字符")
                }
            }
            VS(16)
        }
    }
}

/**
 * 26.12.53：同名歌单冲突询问。
 *
 * 进入应用时只登记冲突、不打断用户；等用户**点进该歌单**才弹这一层，
 * 三选一后由 VM 执行「本地覆盖云端 / 云端覆盖本地 / 共存」并进入歌单页。
 */
@Composable
fun PlaylistConflictSheet(vm: MainViewModel, c: PlaylistConflict) {
    val local = vm.playlists.firstOrNull { it.id == c.localId }
    GoSheet({ vm.dismissPlaylistConflict() }, "歌单冲突") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp)) {
            Txt("「${c.cloudName}」在本地与网易云的内容不一致", 17, weight = FontWeight.SemiBold)
            VS(10)
            Txt("本地 ${local?.songs?.size ?: 0} 首 · 网易云 ${c.cloudSongs.size} 首", 14)
            VS(8)
            Txt("请选择保留方式，选完会直接进入歌单", 14)
            VS(20)
            GoButton("保留本地（覆盖网易云）", primary = true) {
                vm.resolvePlaylistConflict(0)
            }
            VS(10)
            GoButton("保留网易云（覆盖本地）") { vm.resolvePlaylistConflict(1) }
            VS(10)
            GoButton("两者共存") { vm.resolvePlaylistConflict(2) }
            VS(12)
            GoButton("稍后再说") { vm.dismissPlaylistConflict() }
        }
    }
}

@Composable
fun ConfirmDialog(text: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    GoSheet(onDismiss, "确认操作") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp)) {
            Txt(text, 17, weight = FontWeight.SemiBold)
            VS(24)
            Row(verticalAlignment = Alignment.CenterVertically) {
                GoButton("删除", primary = true) { onOk() }
                HS(12)
                GoButton("取消") { onDismiss() }
            }
        }
    }
}

/**
 * 26.11.96：点击「下载」后的两段式弹窗。
 *
 * 打开时先显示「正在查询实际可用音质…」（VM 并发探测网易云各档位），
 * 查完列出真实可用档位供选择；选完才按该档位下载。查询失败会退回常用档位，
 * 不会把用户卡在转圈里。
 */
@Composable
fun DownloadQualitySheet(vm: MainViewModel, pick: MainViewModel.DownloadPick) {
    val go = LocalGo.current
    val levels = vm.downloadLevels
    GoSheet({ vm.closeDownloadPick() }, "下载 · 选择音质") {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Txt("已选 ${pick.songs.size} 首", 13, color = go.muted)
            VS(12)
            if (levels == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = go.primary,
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    HS(10)
                    Txt("正在查询实际可用音质…", 14, color = go.on)
                }
                VS(8)
            } else {
                vm.downloadLevelsNote.takeIf { it.isNotBlank() }?.let {
                    Txt(it, 12, color = go.muted)
                    VS(12)
                }
                if (levels.isEmpty()) {
                    Txt("没有确认可用的档位", 13, color = go.muted)
                    VS(12)
                    GoButton("重新查询") { vm.retryDownloadLevels() }
                    VS(8)
                    GoButton("仍按常用档位下载") { vm.downloadFallbackLevels() }
                } else {
                    levels.forEach { lv ->
                        val n = vm.downloadLevelCount[lv] ?: 0
                        val done = pick.songs.count { vm.isDownloadedWithQuality(it.ssid, lv) }
                        Row(
                            Modifier.fillMaxWidth().height(52.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(go.surfaceHi)
                                .clickable { vm.confirmDownloadPick(lv) }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Txt(vm.downloadLevelLabel(pick.songs, lv), 15,
                                Modifier.weight(1f), color = go.on)
                            Txt(
                                "$n/${pick.songs.size} 首可用" +
                                    if (done > 0) " · 已下载 $done 首" else "",
                                12, color = go.muted,
                            )
                        }
                        VS(8)
                    }
                    if (vm.downloadProbeUnknown > 0 || vm.downloadProbeBlocked) {
                        GoButton("重新查询未确认档位") { vm.retryDownloadLevels() }
                        VS(8)
                    }
                }
            }
            VS(16)
            GoButton("取消") { vm.closeDownloadPick() }
        }
    }
}

/**
 * 音质选择：批量下载前先选档位。
 *
 * 选项由调用方按歌单内容拼好（网易云档位 / 本地音质键），
 * 选中后回传音质键；取消或关闭回传 null。
 */
@Composable
fun QualityPickDialog(
    title: String,
    options: List<Pair<String, String>>,
    onPick: (String?) -> Unit,
) {
    val go = LocalGo.current
    GoSheet({ onPick(null) }, title) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            if (options.isEmpty()) {
                Txt("没有可选音质", 13, color = go.muted)
            } else {
                options.forEach { (key, label) ->
                    Row(
                        Modifier.fillMaxWidth().height(52.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(go.surfaceHi)
                            .clickable { onPick(key) }
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { Txt(label, 15, color = go.on) }
                    VS(8)
                }
            }
            VS(16)
            GoButton("取消") { onPick(null) }
        }
    }
}

// =====================================================================
// 二级页面
// =====================================================================

@Composable
fun TopBar(vm: MainViewModel, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(Icons.AutoMirrored.Outlined.ArrowBack, "返回", size = 44.dp) {
            vm.popPage()
        }
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

@Composable
fun ActionRow(vm: MainViewModel, songs: List<Song>, name: String, cover: String?, link: String) {
    val ctx = LocalContext.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GoButton("下载", icon = Icons.Outlined.Download) { vm.download(songs) }
        GoButton("分享", icon = Icons.Outlined.Share) { shareText(ctx, "$name $link") }
        // 26.11.82：专辑页按专辑 id 分享；本地分组没有 id 时退化为文本私信
        GoButton("私聊分享", icon = Icons.Outlined.ChatBubbleOutline) {
            val aid = songs.firstOrNull { it.nmAlbumId > 0 }?.nmAlbumId ?: 0L
            if (aid > 0) vm.beginShare(MainViewModel.ShareItem("album", aid, name, cover))
            else vm.beginShare(
                MainViewModel.ShareItem("text", name = name, cover = cover, text = name),
            )
        }
        GoButton("加入歌单", icon = Icons.AutoMirrored.Outlined.PlaylistAdd) { vm.pick(songs.map { it.ssid }, name, cover) }
        GoButton("新建歌单", icon = Icons.Outlined.Add) {
            vm.createPlaylist(name, songs.map { it.ssid }, cover)
            vm.toast("已新建歌单")
        }
    }
}

@Composable
fun AlbumPage(vm: MainViewModel, s: Screen.Album) = AppleAlbumPage(vm, s)

@Composable
fun ArtistPage(vm: MainViewModel, s: Screen.Artist) = AppleArtistPage(vm, s)

@Composable
fun PlaylistPage(vm: MainViewModel, s: Screen.PlaylistPage) {
    val go = LocalGo.current
    val p = vm.playlists.firstOrNull { it.id == s.id }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (p == null) {
        LaunchedEffect(Unit) { if (vm.stack.isNotEmpty()) vm.stack.removeAt(vm.stack.lastIndex) }
        return
    }
    val songs = remember(p.songs, vm.songs) { vm.songsByIds(p.songs) }
    val rs = rememberReorderState()
    Column(Modifier.fillMaxSize()) {
        TopBar(vm) {
            IconBtn(Icons.Outlined.Edit, "重命名歌单") { renaming = true }
            IconBtn(Icons.Outlined.Delete, "删除歌单") { deleting = true }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    HigPageTitle(p.name, go)
                    Txt("${songs.size} 首", 12, color = go.muted)
                    VS(12)
                    Row(Modifier.fillMaxWidth()) {
                        GoButton("播放全部", icon = Icons.Outlined.PlayArrow, primary = true, enabled = songs.isNotEmpty()) {
                            vm.playSongs(songs, 0)
                        }
                        Spacer(Modifier.width(8.dp))
                        GoButton(
                            "下载全部", icon = Icons.Outlined.Download,
                            enabled = songs.isNotEmpty() && !vm.nmSyncing,
                        ) { vm.download(songs) }
                    }
                    Spacer(Modifier.height(8.dp))
                    GoButton("私聊分享歌单", icon = Icons.Outlined.ChatBubbleOutline) {
                        if (p.nmId > 0) vm.beginShare(
                            MainViewModel.ShareItem("playlist", p.nmId, p.name, p.cover),
                        ) else vm.toast("本地歌单没有云端 id，无法发送歌单私信")
                    }

                }
            }
            reorderItems(
                rs, songs, 64.dp,
                onMove = { f, t -> vm.movePl(p.id, f, t) },
                key = { _, song -> song.ssid },
            ) { i, song, handle ->
                Row(
                    Modifier.fillMaxSize().clickable { vm.playSongs(songs, i) }.padding(start = 4.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(handle.size(40.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.DragHandle, "拖动排序", tint = go.muted)
                    }
                    Cover(song.coverUrl, Modifier.size(48.dp), 8.dp)
                    HS(12)
                    Column(Modifier.weight(1f)) {
                        Txt(
                            song.title, 15, weight = FontWeight.Medium,
                            color = if (song.ssid == vm.curSsid) go.primary else go.on, maxLines = 1,
                        )
                        Txt("${song.artist} · ${song.album}", 12, color = go.muted, maxLines = 1)
                    }
                    IconBtn(Icons.Outlined.Close, "从歌单移除") { vm.removeFromPl(p.id, song.ssid) }
                }
            }
        }
    }
    if (renaming) NameDialog("重命名歌单", p.name, { renaming = false }) { vm.renamePlaylist(p.id, it); renaming = false }
    if (deleting) ConfirmDialog("删除歌单“${p.name}”？", { deleting = false }) {
        deleting = false
        vm.deletePlaylist(p.id)
        if (vm.stack.isNotEmpty()) vm.stack.removeAt(vm.stack.lastIndex)
    }
}


// =====================================================================
// 全屏播放页
// =====================================================================

@Composable
fun FullPlayer(vm: MainViewModel) {
    val go = LocalGo.current
    val s = vm.currentSong
    val cfg = LocalConfiguration.current
    // 横屏（宽 > 高）或屏幕足够宽时，用「左播放器 / 右旋转歌词」的双栏布局
    val wide = cfg.screenWidthDp > cfg.screenHeightDp || cfg.screenWidthDp >= 720
    // 横屏摄像头间隔：只给「内容」加内边距，黑色背景与模糊封面照旧铺满到
    // 屏幕最左侧（背景延伸），避免左边留一条和播放页底色不同的窄条。
    val sideInset = if (isLandscape()) statusBarHeightDp() else 0.dp
    // 优先读已落盘的封面缓存，避免大图再走一次网络
    val bgModel = remember(s?.coverUrl) {
        imageModel(ImageCache.cached(s?.coverUrl) ?: s?.coverUrl)
    }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { } }) {
        // 背景：模糊放大的专辑封面
        if (bgModel != null) {
            AsyncImage(
                bgModel, null, Modifier.fillMaxSize().blur(40.dp),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
            )
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
        // 控制条默认收起，只由最右侧箭头手动展开 / 收起。
        // 横屏下不做任何自动收起：展开后一直保持，直到用户自己点箭头收起，
        // 或退出播放页（组合销毁后状态自然重置）。
        var ctrlOpen by remember { mutableStateOf(false) }
        // ---------- 内容区：始终占满整屏 ----------
        // 操作栏不再参与这一层的布局（见下面的浮层），所以展开 / 收起
        // 都不会改变专辑与歌词可用的高度 —— 之前操作栏和拦截层都在 Column 里，
        // 展开时把内容区压掉 100 多 dp，专辑被缩小、歌词中心也被推到偏下。
        Box(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(start = 16.dp + sideInset, end = 16.dp),
        ) {
            if (s != null) {
                if (wide) {
                    WidePlayerPane(vm, s, Modifier.fillMaxSize())
                } else {
                    // 竖屏顶部留出一个操作栏的高度，避免内容被浮层挡住
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(top = 48.dp)
                            .verticalScroll(rememberScrollState()),
                    ) { PlayerBody(vm, s, true) }
                }
            }
        }
        // ---------- 操作栏：独立浮层，浮在内容之上、不占布局空间 ----------
        Box(
            Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(start = 16.dp + sideInset, end = 16.dp),
        ) {
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    // 横屏左上角用「×」，竖屏保持向下箭头；都是关闭播放器
                    IconBtn(
                        if (wide) Icons.Outlined.Close else Icons.Outlined.KeyboardArrowDown,
                        "关闭", size = 44.dp,
                    ) { vm.showPlayer = false }
                    if (wide && s != null) {
                        // 折叠区：向左展开、向右收起。
                        // 不用 AnimatedVisibility：Row 作用域里的那个重载已废弃，
                        // 直接按状态显示 / 隐藏，行为一样且不受影响。
                        // 容器自己也吃掉点击：收起时这块是空的，点上去会穿透到歌词
                        Box(
                            Modifier
                                .weight(1f)
                                .noRippleClickable { /* 只拦截穿透，不做任何事 */ },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (ctrlOpen) WideTopControls(vm, s)
                        }
                        // 箭头：收起时朝下（v），展开时朝左（<）
                        IconBtn(
                            if (ctrlOpen) Icons.AutoMirrored.Outlined.KeyboardArrowLeft
                            else Icons.Outlined.KeyboardArrowDown,
                            if (ctrlOpen) "收起控制条" else "展开控制条",
                            size = 34.dp,
                        ) { ctrlOpen = !ctrlOpen }
                    }
                }
                // 操作栏展开时，在「操作栏下方 / 歌词上方」插一层完全透明的拦截层。
                // 点操作栏的按钮或按钮之间的空隙时，事件会被这一层吃掉，
                // 不再穿透到下面的歌词（之前点操作栏会跳歌词就是这么来的）。
                // 同样是浮层的一部分，不占内容区的高度
                if (wide && s != null && ctrlOpen) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(32.dp)
                            .noRippleClickable { /* 只拦截穿透，不做任何事 */ },
                    )
                }
            }
        }
    }
}

/**
 * 横屏 / 桌面端播放器：
 * 左半边是播放器区（大封面 → 歌手 → 专辑名 → 单色进度条 → 控制按钮），
 * 右半边是中心旋转式歌词。
 */
@Composable
fun WidePlayerPane(vm: MainViewModel, s: Song, modifier: Modifier = Modifier) {
    val go = LocalGo.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        // 歌词宽度按「屏幕 - 专辑 - 间隔」的剩余算：
        // 控制区移到顶部后，专辑右边剩下的整块都给歌词，单行能更长
        val albumW = maxWidth * 0.34f
        val gap = 16.dp
        val lyricW = (maxWidth - albumW - gap).coerceAtLeast(120.dp)
        Row(Modifier.fillMaxSize()) {
            // ---------- 左：专辑封面 / 歌手 / 歌名 / 专辑名（位置不变） ----------
            BoxWithConstraints(
                Modifier.width(albumW).fillMaxHeight().padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                val coverSize = minOf(maxWidth * 0.66f, maxHeight * 0.56f).coerceAtLeast(80.dp)
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // 专辑：封面
                    Cover(
                        s.coverUrl,
                        Modifier.size(coverSize).clickable {
                            vm.showPlayer = false
                            vm.openNmSongAlbum(s)
                        },
                        16.dp,
                        hd = true,
                    )
                    VS(10)
                    // 歌手
                    Txt(
                        s.artist, 13, color = Color.White.copy(alpha = 0.72f), maxLines = 1,
                        modifier = Modifier.clickable {
                            vm.showPlayer = false
                            vm.requestArtistChoice(s)
                        }.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                    VS(4)
                    // 歌名
                    MarqueeText(s.title, 20, FontWeight.Bold, Modifier.fillMaxWidth(), align = TextAlign.Center)
                    VS(2)
                    // 专辑名
                    Txt(s.album.ifBlank { "未知专辑" }, 12, color = go.muted, maxLines = 1)
                }
            }
            Spacer(Modifier.width(gap))
            // ---------- 右：歌词区（左移到专辑旁，字号更大、可见行数更多） ----------
            Box(
                Modifier
                    .width(lyricW)
                    .fillMaxHeight()
                    // 整体上移，让当前这一句落在屏幕中线上：
                    // 内容区带 statusBars / navigationBars 留白，容器中心会比
                    // 屏幕中线偏下一点。底部留白的二分之一就是上移量，
                    // 所以这里取 [ARC_LYRIC_LIFT_WIDE] 的两倍。
                    //
                    // 不用 Modifier.offset：Box 作用域里还有 BoxScope.offset，
                    // 两者会构成重载歧义，编译过不去。
                    .padding(bottom = (ARC_LYRIC_LIFT_WIDE * 2).dp),
            ) {
                ArcLyrics(
                    vm.lyricRows, vm.lyricRowIndex,
                    Modifier.fillMaxSize(), vm.lyricLoading,
                    curColor = go.primary,
                    // 译文跟着一起显示；已经有译文后点翻译按钮会关掉它
                    showTrans = vm.showTrans,
                    // 行距缩小 -> 一屏能看到的歌词行数更多
                    rowSpacingDp = ARC_ROW_SPACING_DP_WIDE,
                    curSp = ARC_CUR_SP_WIDE,
                    otherSp = ARC_OTHER_SP_WIDE,
                    radiusBoost = ARC_RADIUS_BOOST_WIDE,
                    minSpan = ARC_MIN_SPAN_WIDE,
                    onRetry = { vm.reloadLyric() },
                ) { vm.seekTo(it) }
            }
        }
    }
}

/**
 * 横屏顶部控制条：关闭键旁边的一整排，默认收起。
 * [v] 箭头点一次向左展开（箭头转向左），再点一次向右收起（箭头转向下）。
 * 关闭键始终显示，不受折叠影响。
 */
@Composable
fun WideTopControls(vm: MainViewModel, s: Song) {
    val ctx = LocalContext.current
    // 展开后是「两行」：第一行功能按钮，第二行进度条 + 播放控制。
    // 每行都横向可滚动，按钮多时不会被挤成窄条；整块吃掉空隙点击，
    // 不然点空隙会穿透到下面的歌词。
    Column(
        Modifier
            .fillMaxWidth()
            .noRippleClickable { /* 只拦截穿透，不做任何事 */ },
    ) {
        // ---------- 第一行：分享 / 下载 / 收藏 / MV / 翻译 / 均衡器 / 音质 / 倍速 ----------
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .height(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PIconBtn("share", "分享", size = PlayerIconSpec.Func, tint = Color.White) {
                shareText(ctx, "${s.title} - ${s.artist} ${vm.songLink(s.ssid)}")
            }
            HS(6)
            PIconBtn("download", "下载", size = PlayerIconSpec.Func, tint = Color.White) {
                vm.download(listOf(s))
            }
            HS(6)
            PIconBtn(
                "add", "加入歌单",
                size = PlayerIconSpec.Func, tint = Color.White,
            ) { vm.pick(listOf(s.ssid), s.title, s.coverUrl) }
            // MV：确认过真能播才显示（mvId>0 只说明接口给了 id，见 vm.mvAvailable）
            LaunchedEffect(s.ssid) { vm.probeMv(s) }
            if (vm.mvAvailable(s)) {
                HS(6)
                MvIconButton({ vm.playMv() }, tint = Color.White, size = PlayerIconSpec.Func)
            }
            // 翻译：歌词里有非中文才出现
            if (vm.lyricNeedTrans) {
                HS(6)
                TransIconButton(
                    { vm.translateLyric() }, tint = Color.White, size = PlayerIconSpec.Func,
                    active = vm.lyricHasTrans && vm.showTrans, loading = vm.transLoading,
                )
            }
            HS(6)
            EqIconButton(
                { vm.showEq = true }, tint = Color.White, size = PlayerIconSpec.Func,
                active = vm.eqConfig.enabled,
            )
            HS(6)
            SurroundIconButton(
                { vm.showSurround = true }, size = PlayerIconSpec.Func,
                active = vm.surroundOn,
            )
            HS(6)
            PIconBtn(
                "record", "录制视频",
                size = PlayerIconSpec.Func, tint = Color.White,
            ) { vm.showRecorder = true }
            HS(6)
            QualityMenu(vm, Color.White)
            HS(6)
            SpeedMenu(vm, Color.White)
        }
        // ---------- 第二行：进度条 / 时间 / 上一首 / 播放 / 下一首 / 列表 / 循环 ----------
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .height(46.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SimpleSeekBar(
                vm.positionMs, vm.durationMs,
                Modifier.width(180.dp),
            ) { vm.seekTo(it) }
            HS(8)
            Txt(
                "${fmt(vm.positionMs)} / ${fmt(vm.durationMs)}", 11,
                color = Color.White.copy(alpha = 0.65f),
            )
            HS(10)
            PIconBtn("prev", "上一首", size = PlayerIconSpec.Func, tint = Color.White) { vm.prev() }
            HS(6)
            PIconBtn(
                if (vm.isPlaying) "pause" else "play",
                if (vm.isPlaying) "暂停" else "播放",
                size = PlayerIconSpec.Func, box = 34.dp, tint = Color.Black, bg = Color.White,
            ) { vm.togglePlay() }
            HS(6)
            PIconBtn("next", "下一首", size = PlayerIconSpec.Func, tint = Color.White) { vm.next() }
            HS(10)
            PIconBtn(
                "queue", "播放列表",
                size = PlayerIconSpec.Func, tint = Color.White,
            ) { vm.showQueue = true }
            HS(6)
            PIconBtn(
                when (vm.playMode) {
                    0 -> "repeat"
                    1 -> "shuffle"
                    else -> "repeat_one"
                },
                listOf("列表循环", "随机播放", "单曲循环")[vm.playMode],
                size = PlayerIconSpec.Func, tint = Color.White,
            ) { vm.cycleMode() }
        }
    }
}

/**
 * 简洁版单色进度条：细轨道 + 白色进度，可点可拖。
 *
 * 触摸区比轨道本身高不少（32dp），并且加了圆点滑块，
 * 手指容易按准；不拖动时圆点淡出，保持原本的简洁感。
 */
@Composable
fun SimpleSeekBar(
    position: Long,
    duration: Long,
    // modifier 必须放在 onSeek 之前：尾随 lambda 会匹配最后一个参数，
    // 若 onSeek 在前、modifier 在后，SimpleSeekBar(a, b) { ... } 里的
    // lambda 会被当成 modifier，编译报类型不符 + 缺少 onSeek
    modifier: Modifier = Modifier,
    /** 26.11.53：进度条颜色可由调用方指定；播放器传与按钮一致的对比色 */
    color: Color = Color.White,
    onSeek: (Long) -> Unit,
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var w by remember { mutableIntStateOf(1) }
    val frac = drag ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Box(
        modifier.fillMaxWidth().height(32.dp)
            .onSizeChanged { w = it.width.coerceAtLeast(1) }
            .pointerInput(duration) {
                // 单击也能跳：不用非得按住拖
                detectTapGestures { o ->
                    if (duration > 0) onSeek(((o.x / w).coerceIn(0f, 1f) * duration).toLong())
                }
            }
            .pointerInput(duration) {
                detectDragGestures(
                    onDragStart = { o -> drag = (o.x / w).coerceIn(0f, 1f) },
                    onDrag = { change, _ -> drag = (change.position.x / w).coerceIn(0f, 1f) },
                    onDragEnd = {
                        drag?.let { f -> if (duration > 0) onSeek((f * duration).toLong()) }
                        drag = null
                    },
                    onDragCancel = { drag = null },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(3.dp).background(color.copy(alpha = 0.22f), CircleShape))
        Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).height(3.dp).background(color, CircleShape))
        // 拖动时显示圆点，方便对准
        Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)), contentAlignment = Alignment.CenterEnd) {
            Box(
                Modifier.size(if (drag != null) 12.dp else 8.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = if (drag != null) 1f else 0.75f)),
            )
        }
    }
}

/**
 * 竖屏播放器的主体：封面 → 歌名 → 歌手 → 歌词预览 → 功能键 → 进度条 → 控制按钮。
 *
 * 这一版按原始排版恢复：之前补回代码时凭记忆重写，把顺序改成了
 * 歌手→歌名→专辑名、播放按钮改成了白底、歌词预览区也丢了，看着和原来不一样。
 * 保留的有意改动：进度条用 SimpleSeekBar（圆点滑块 + 单击跳转），
 * 封面与歌手点击走网易云的 openNmSong* （比原来的 stack.add 更准）。
 */
@Composable
fun PlayerBody(vm: MainViewModel, s: Song, snippet: Boolean) {
    val go = LocalGo.current
    val ctx = LocalContext.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val coverSize = minOf(maxWidth * 0.86f, 360.dp)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            Cover(
                s.coverUrl,
                Modifier.size(coverSize).clickable {
                    vm.showPlayer = false
                    vm.openNmSongAlbum(s)
                },
                20.dp,
                hd = true,
            )
            VS(20)
            // 歌名
            MarqueeText(s.title, 22, FontWeight.Bold, Modifier.fillMaxWidth(), align = TextAlign.Center)
            VS(4)
            // 歌手：点进去看歌手
            Txt(
                s.artist, 14, color = go.muted, maxLines = 1,
                modifier = Modifier.clickable {
                    vm.showPlayer = false
                    vm.requestArtistChoice(s)
                }.padding(horizontal = 12.dp, vertical = 6.dp),
            )

            // 歌词预览：三行，点一下打开整份歌词
            if (snippet) {
                VS(8)
                val idx = vm.lyricIndex
                val lines = vm.lyric
                Column(
                    Modifier.fillMaxWidth().height(84.dp).clickable { vm.showLyrics = true },
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                    // Column 用 verticalArrangement，没有 verticalAlignment 这个参数
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (lines.isEmpty()) {
                        NoLyricsHint({ vm.reloadLyric() }, 14, go.muted)
                    } else {
                        val i = idx.coerceAtLeast(0)
                        listOf(i - 1, i, i + 1).forEach { k ->
                            val t = lines.getOrNull(k)?.text ?: ""
                            Txt(
                                zhText(t), if (k == i) 17 else 14,
                                weight = if (k == i) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (k == i && idx >= 0) go.primary else go.muted,
                                maxLines = 1, align = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            VS(8)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                PIconBtn("share", "分享") {
                    shareText(ctx, "${s.title} - ${s.artist} ${vm.songLink(s.ssid)}")
                }
                PIconBtn("download", "下载") { vm.download(listOf(s)) }
                PIconBtn("add", "加入歌单") {
                    vm.pick(listOf(s.ssid), s.title, s.coverUrl)
                }
                // MV：确认过真能播才显示（mvId>0 只说明接口给了 id，见 vm.mvAvailable）
                LaunchedEffect(s.ssid) { vm.probeMv(s) }
                if (vm.mvAvailable(s)) {
                    MvIconButton({ vm.playMv() }, tint = go.on, size = PlayerIconSpec.Func)
                }
                // 翻译：歌词里有非中文才出现
                if (vm.lyricNeedTrans) {
                    TransIconButton(
                        { vm.translateLyric() }, tint = go.on, size = PlayerIconSpec.Func,
                        active = vm.lyricHasTrans && vm.showTrans, loading = vm.transLoading,
                    )
                }
                EqIconButton(
                    { vm.showEq = true }, tint = go.on, size = PlayerIconSpec.Func,
                    active = vm.eqConfig.enabled,
                )
                // 竖屏此前只有均衡器、没有 3D 环绕入口；横屏第一行早就有了。
                // 同一个 SurroundSheet 弹层与横竖屏无关，补上按钮即可打开。
                SurroundIconButton(
                    { vm.showSurround = true }, tint = go.on, size = PlayerIconSpec.Func,
                    active = vm.surroundOn,
                )
                PIconBtn(
                    "record", "录制视频",
                    size = PlayerIconSpec.Func, tint = go.on,
                ) { vm.showRecorder = true }
                QualityMenu(vm)
                SpeedMenu(vm)
            }
            VS(8)
            SimpleSeekBar(vm.positionMs, vm.durationMs) { vm.seekTo(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(fmt(vm.positionMs), 12, color = go.muted, tnum = true)
                Txt(fmt(vm.durationMs), 12, color = go.muted, tnum = true)
            }
            VS(8)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                PIconBtn(
                    when (vm.playMode) {
                        0 -> "repeat"
                        1 -> "shuffle"
                        else -> "repeat_one"
                    },
                    listOf("列表循环", "随机播放", "单曲循环")[vm.playMode], size = PlayerIconSpec.Func, box = 44.dp,
                ) { vm.cycleMode() }
                PIconBtn("prev", "上一首", size = PlayerIconSpec.Func, box = 44.dp) { vm.prev() }
                PIconBtn(
                    if (vm.isPlaying) "pause" else "play",
                    if (vm.isPlaying) "暂停" else "播放",
                    size = PlayerIconSpec.Main, box = 56.dp, tint = OnPrimary, bg = go.primary,
                ) { vm.togglePlay() }
                PIconBtn("next", "下一首", size = PlayerIconSpec.Func, box = 44.dp) { vm.next() }
                PIconBtn("queue", "播放列表", size = PlayerIconSpec.Func, box = 44.dp) { vm.showQueue = true }
            }
            VS(16)
        }
    }
}

// =====================================================================
// 音质 / 倍速菜单
// =====================================================================

/**
 * 翻译按钮：就是一个「译」字。
 *
 * 之前画的是 Material Icons 的 translate（「文」字形），辨识度不高；
 * 直接用汉字反而一眼就懂，也不用再管图标集里有没有对应图形。
 *
 * [active] 已经有译文时换成主题色，表示「这篇已经翻过了」；
 * [loading] 正在整篇翻译时转圈。
 */
@Composable
fun TransIconButton(
    onClick: () -> Unit,
    tint: Color = LocalGo.current.on,
    size: Dp = PlayerIconSpec.Func,
    hit: Dp = 36.dp,
    active: Boolean = false,
    loading: Boolean = false,
) {
    val go = LocalGo.current
    Box(
        Modifier.size(hit).clickScale(true, onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = tint, modifier = Modifier.size(size * 0.7f), strokeWidth = 2.dp,
            )
        } else {
            Txt(
                "译",
                size.value.roundToInt(),
                color = if (active) go.primary else tint,
                weight = FontWeight.Bold,
            )
        }
    }
}

/**
 * MV 按钮：改用统一图标包的 mv 蒙版，与桌面端及同一排按钮共用同一套图形。
 */
@Composable
fun MvIconButton(
    onClick: () -> Unit,
    tint: Color = LocalGo.current.on,
    size: Dp = PlayerIconSpec.Func,
    hit: Dp = 36.dp,
) {
    PIconBtn("mv", "MV", size = size, minHit = hit, tint = tint, onClick = onClick)
}

/** 音质菜单。[tint] 为 null 时用文字按钮（设置页）；传颜色时用图标按钮（播放器控制区） */
@Composable
fun QualityMenu(vm: MainViewModel, tint: Color = LocalGo.current.on) {
    // 非网易云歌曲没有在线多档位，不显示这个菜单
    if (!vm.nmQualityMode) return
    var open by remember { mutableStateOf(false) }
    val go = LocalGo.current
    // 只置灰「确认没有音源」的档位。探测失败没探出来的保持可点 ——
    // 之前把探测失败也当「无」，菜单全灰；而调用方拿到空列表又回退成
    // 显示全部，于是变成「没有的也显示有」
    val absent = vm.qualitiesAbsent
    val cur = vm.curLevel
    Box {
        PIconBtn("quality", "音质", size = PlayerIconSpec.Func, tint = tint) {
            // 打开菜单才探测：探测要十几个请求，切歌时跑它会拖慢起播
            vm.probeQualities()
            // 26.12.42：插入歌的档位与名称直接读索引，打开菜单不再发探测请求
            open = true
        }
        DropdownMenu(open, { open = false }) {
            // 26.12.18：插入曲库只列 playLinks 真正提供的档位，标签用索引里的中文名
            // 26.12.42：插入歌只列 playLinks 里真实存在的档位，
            // 没有固定全档兜底；网易云仍用 NM_LEVELS（音质绝对正确，不动）。
            val ins = InsertLib.isInsert(vm.curSsid)
            val menuLevels = if (ins) InsertLib.levels(vm.curSsid!!) else NM_LEVELS
            menuLevels.forEach { lv ->
                val lvLabel = if (ins) InsertLib.levelLabel(vm.curSsid!!, lv)
                    else nmLevelLabel(lv)
                val ok = ins || lv !in absent
                val sel = lv == cur
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Txt(
                                lvLabel, 14,
                                color = when {
                                    !ok -> go.muted.copy(alpha = 0.45f)
                                    sel -> go.primary
                                    else -> go.on
                                },
                                weight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            HS(8)
                            when {
                                sel -> Txt("✓", 14, color = go.primary)
                                !ok -> Txt("无音源", 11, color = go.muted.copy(alpha = 0.6f))
                            }
                        }
                    },
                    onClick = {
                        open = false
                        when {
                            !ok -> vm.toast("这首歌没有${lvLabel}的音源")
                            sel -> Unit
                            else -> {
                                vm.updateQuality(lv)
                                vm.toast("已切换到${lvLabel}")
                            }
                        }
                    },
                    enabled = ok,
                )
            }
        }
    }
}

/** 倍速菜单 */
@Composable
fun SpeedMenu(vm: MainViewModel, tint: Color = LocalGo.current.on) {
    var open by remember { mutableStateOf(false) }
    Box {
        PIconBtn("speed", "倍速", size = PlayerIconSpec.Func, tint = tint) { open = true }
        DropdownMenu(open, { open = false }) {
            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { sp ->
                DropdownMenuItem(
                    { Txt(if (sp == 1f) "正常" else "${sp}x", 14) },
                    {
                        vm.updateSpeed(sp)
                        open = false
                    },
                )
            }
        }
    }
}

// =====================================================================
// 歌词
// =====================================================================

/**
 * 中心旋转式歌词（滚轮）。
 *
 * 当前行固定在正中，其余行绕一个圆柱面分布在上下两侧：
 * 越远的行越小、越淡、绕 X 轴转得越多，形成滚轮的透视感。
 * 上下滑动可以旋转选行，点某一行直接跳到那一句。
 */
@Composable
fun WheelLyrics(
    lines: List<LrcLine>,
    idx: Int,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    onRetry: () -> Unit = {},
    onSeek: (Long) -> Unit,
) {
    if (lines.isEmpty()) {
        // 还在请求时显示「正在加载」，只有确认拿不到才说「暂无歌词」
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (loading) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(14.dp), strokeWidth = 2.dp,
                    )
                    HS(8)
                    Txt("正在加载歌词…", 14, color = Color.White.copy(alpha = 0.7f))
                }
            } else {
                NoLyricsHint(onRetry, 14, Color.White.copy(alpha = 0.55f))
            }
        }
        return
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val rowH = with(density) { 52.dp.toPx() }
    // 每行占的圆心角：越小排列越平，越大透视越明显
    val angleDeg = 11f
    val angleRad = angleDeg * 0.017453292f
    val radius = rowH / sin(angleRad)
    val offset = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }
    // 手动操作后的冷却时间：这段时间内不自动跟随播放进度
    var manualUntil by remember { mutableLongStateOf(0L) }
    val last = lines.lastIndex.coerceAtLeast(0).toFloat()

    // 跟播：当前行变化时滚到正中
    LaunchedEffect(idx, lines.size) {
        if (idx >= 0 && !dragging && System.currentTimeMillis() > manualUntil) {
            offset.animateTo(idx.toFloat().coerceIn(0f, last), spring(stiffness = Spring.StiffnessLow))
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .pointerInput(lines) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragging = true
                            manualUntil = Long.MAX_VALUE
                            scope.launch { offset.stop() }
                        },
                        onDragEnd = {
                            dragging = false
                            // 松手后对齐到最近的一行，冷却 4 秒再恢复跟播
                            manualUntil = System.currentTimeMillis() + 4000
                            scope.launch {
                                offset.animateTo(
                                    offset.value.roundToInt().toFloat().coerceIn(0f, last),
                                    spring(stiffness = Spring.StiffnessLow),
                                )
                            }
                        },
                        onDragCancel = {
                            dragging = false
                            manualUntil = System.currentTimeMillis() + 4000
                        },
                        onVerticalDrag = { _, dragAmount ->
                            // 手指向上（dragAmount 为负）时看后面的行
                            val d = -dragAmount / rowH
                            scope.launch { offset.snapTo((offset.value + d).coerceIn(0f, last)) }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            val cur = offset.value
            val span = 7
            val from = (cur - span).toInt().coerceAtLeast(0)
            val to = (cur + span).toInt().coerceAtMost(lines.lastIndex)
            for (i in from..to) {
                val d = i - cur
                val theta = d * angleRad
                val y = radius * sin(theta)
                val depth = cos(theta).coerceAtLeast(0f)
                val fade = (1f - abs(d) / (span + 1f)).coerceIn(0f, 1f)
                val isCur = abs(d) < 0.5f
            Text(
                zhText(lines[i].text),
                Modifier
                    .graphicsLayer {
                        translationY = y
                        rotationX = d * angleDeg
                        scaleX = 0.88f + 0.12f * depth
                        scaleY = 0.88f + 0.12f * depth
                        alpha = 0.16f + 0.84f * fade
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    }
                    .clickable(enabled = lines[i].timeMs >= 0) {
                        manualUntil = System.currentTimeMillis() + 6000
                        onSeek(lines[i].timeMs)
                    }
                    .padding(horizontal = 28.dp, vertical = 3.dp),
                color = Color.White,
                fontSize = if (isCur) 19.sp else 16.sp,
                lineHeight = if (isCur) 30.sp else 26.sp,
                fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                // 左侧对齐
                textAlign = TextAlign.Start,
                // 不裁剪：超过宽度就换行
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
}

/**
 * 以中心为圆心的圆形滚动歌词。
 *
 * 歌词沿以封面中心为圆心、[radius] 为半径的圆周排列：
 * 当前行固定在正上方（12 点方向），其余行按角度分布在两侧并绕圆心旋转，
 * 字身沿切线方向对齐，越远越小越淡。
 * 上下滑动可以手动旋转圆盘，点某一行直接跳到那一句。
 */
@Composable
fun CircleLyrics(
lines: List<LrcLine>,
idx: Int,
radius: Dp,
modifier: Modifier = Modifier,
loading: Boolean = false,
onRetry: () -> Unit = {},
onSeek: (Long) -> Unit,
) {
if (lines.isEmpty()) {
    // 还在请求时显示「正在加载」，只有确认拿不到才说「暂无歌词」
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    color = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(14.dp), strokeWidth = 2.dp,
                )
                HS(8)
                Txt("正在加载歌词…", 13, color = Color.White.copy(alpha = 0.7f))
            }
        } else {
            NoLyricsHint(onRetry, 13, Color.White.copy(alpha = 0.55f))
        }
    }
    return
}
val scope = rememberCoroutineScope()
val density = LocalDensity.current
val rPx = with(density) { radius.toPx() }
// 相邻两行之间夹的角度；弧长用来把手指拖动距离换算成行偏移
val stepDeg = 13f
val stepRad = stepDeg * 0.017453292f
val arcPx = (rPx * stepRad).coerceAtLeast(1f)
val offset = remember { Animatable(0f) }
var dragging by remember { mutableStateOf(false) }
// 手动操作后的冷却时间：这段时间内不自动跟随播放进度
var manualUntil by remember { mutableLongStateOf(0L) }
val last = lines.lastIndex.coerceAtLeast(0).toFloat()

LaunchedEffect(idx, lines.size) {
    if (idx >= 0 && !dragging && System.currentTimeMillis() > manualUntil) {
        offset.animateTo(idx.toFloat().coerceIn(0f, last), spring(stiffness = Spring.StiffnessLow))
    }
}

BoxWithConstraints(modifier.fillMaxSize()) {
    val lineW = maxWidth * 0.62f
    Box(
        Modifier.fillMaxSize()
            .pointerInput(lines) {
                detectVerticalDragGestures(
                    onDragStart = {
                        dragging = true
                        manualUntil = Long.MAX_VALUE
                        scope.launch { offset.stop() }
                    },
                    onDragEnd = {
                        dragging = false
                        // 松手后对齐到最近的一行，冷却 4 秒再恢复跟播
                        manualUntil = System.currentTimeMillis() + 4000
                        scope.launch {
                            offset.animateTo(
                                offset.value.roundToInt().toFloat().coerceIn(0f, last),
                                spring(stiffness = Spring.StiffnessLow),
                            )
                        }
                    },
                    onDragCancel = {
                        dragging = false
                        manualUntil = System.currentTimeMillis() + 4000
                    },
                    onVerticalDrag = { _, dragAmount ->
                        // 手指向上（dragAmount 为负）时看后面的行
                        val d = -dragAmount / arcPx
                        scope.launch { offset.snapTo((offset.value + d).coerceIn(0f, last)) }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val cur = offset.value
        val span = 8
        val from = (cur - span).toInt().coerceAtLeast(0)
        val to = (cur + span).toInt().coerceAtMost(lines.lastIndex)
        for (i in from..to) {
            val d = i - cur
            val theta = d * stepDeg
            val rad = theta * 0.017453292f
            // 圆周坐标：当前行在正上方（角度 0 -> x=0, y=-r）
            val x = rPx * sin(rad)
            val y = -rPx * cos(rad)
            val fade = (1f - abs(d) / (span + 1f)).coerceIn(0f, 1f)
            val isCur = abs(d) < 0.5f
            Text(
                zhText(lines[i].text),
                Modifier
                    .width(lineW)
                    .graphicsLayer {
                        translationX = x
                        translationY = y
                        rotationZ = theta
                        alpha = 0.18f + 0.82f * fade
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    }
                    .clickable(enabled = lines[i].timeMs >= 0) {
                        manualUntil = System.currentTimeMillis() + 6000
                        onSeek(lines[i].timeMs)
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color.White,
                fontSize = if (isCur) 16.sp else 13.sp,
                lineHeight = if (isCur) 22.sp else 18.sp,
                fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                // 左侧对齐
                textAlign = TextAlign.Start,
                // 不裁剪：超过宽度就换行
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
}

/**
 * 圆弧歌词：歌词排在一个真正的圆上。
 *
 * 圆心在左侧，歌词沿圆右侧的弧排列，
 * 每行的位置（沿弧的横纵偏移）与倾斜角（沿半径方向）都由同一个圆心角算出，
 * 所以行与行之间的相对关系是真实的圆周几何，不是各自硬歪一个角度。
 *
 * 定位按「句」走：一句唱完立刻滚到下一句，不做跟播放进度的匀速旋转。
 * 可以上下滑动手动翻看；停手 3 秒后自动回到当前句，中途再滑会重新计时。
 * 当前句用主题色高亮。
 */
@Composable
fun ArcLyrics(
rows: List<LyricRow>,
idx: Int,
modifier: Modifier = Modifier,
loading: Boolean = false,
curColor: Color = Color.White,
showTrans: Boolean = true,
rowSpacingDp: Float = ARC_ROW_SPACING_DP,
curSp: Float = 19f,
otherSp: Float = 15f,
radiusBoost: Float = ARC_RADIUS_BOOST,
minSpan: Int = 1,
onRetry: () -> Unit = {},
onSeek: (Long) -> Unit,
) {
if (rows.isEmpty()) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    color = curColor, modifier = Modifier.size(14.dp), strokeWidth = 2.dp,
                )
                HS(8)
                Txt("正在加载歌词…", 14, color = Color.White.copy(alpha = 0.7f))
            }
        } else {
            NoLyricsHint(onRetry, 14, Color.White.copy(alpha = 0.55f))
        }
    }
    return
}
ArcContent(
    rows = rows, idx = idx, modifier = modifier,
    curColor = curColor, showTrans = showTrans, rowSpacingDp = rowSpacingDp,
    curSp = curSp, otherSp = otherSp,
    radiusBoost = radiusBoost, minSpan = minSpan, onSeek = onSeek,
)
}

@Composable
private fun ArcContent(
rows: List<LyricRow>,
idx: Int,
modifier: Modifier,
curColor: Color,
showTrans: Boolean = true,
rowSpacingDp: Float = ARC_ROW_SPACING_DP,
curSp: Float = 19f,
otherSp: Float = 15f,
radiusBoost: Float = ARC_RADIUS_BOOST,
minSpan: Int = 1,
onSeek: (Long) -> Unit,
) {
val scope = rememberCoroutineScope()
val density = LocalDensity.current
val rowPxDrag = with(density) { (ARC_ROW_SPACING_DP / ARC_DRAG_SENSITIVITY).dp.toPx() }.coerceAtLeast(1f)
// 按句定位：当前句索引变了多少，圆盘就转多少，不做匀速旋转
val base by animateFloatAsState(
    targetValue = idx.coerceAtLeast(0).toFloat(),
    animationSpec = tween(400),
    label = "arcBase",
)
// 手动滑动偏移：直接改状态（不用协程 snapTo），每个拖动事件立即生效，滑动才跟手
var dragOff by remember { mutableFloatStateOf(0f) }
// 停手后回位用的动画偏移
val animOff = remember { Animatable(0f) }
var manualAt by remember { mutableLongStateOf(0L) }
// 位置在这里统一裁剪，边界只依赖歌词行数，不会在拖动中跳变
val cur = (base + animOff.value + dragOff)
    .coerceIn(-0.6f, rows.lastIndex.toFloat() + 0.6f)
// 每滑一次就更新 manualAt，这个协程会重启并重新计时 3 秒
LaunchedEffect(manualAt) {
    if (manualAt == 0L) return@LaunchedEffect
    delay(3000)
    // 把手动偏移交给动画，再平滑回到跟播位置
    animOff.snapTo(animOff.value + dragOff)
    dragOff = 0f
    animOff.animateTo(0f, tween(500))
}

BoxWithConstraints(
    modifier.fillMaxSize()
        .pointerInput(rows) {
            detectVerticalDragGestures(
                onDragStart = { manualAt = System.currentTimeMillis() },
                onDragEnd = { manualAt = System.currentTimeMillis() },
                onDragCancel = { manualAt = System.currentTimeMillis() },
                onVerticalDrag = { _, dragAmount ->
                    // 拖动过程只累加，不做裁剪：
                    // 之前按 base 算上下限，而播放时 base 一直在动，
                    // 边界随之跳变会把 dragOff 反复夹回去，看着就不跟手。
                    // 裁剪改到渲染时统一做
                    dragOff -= dragAmount / rowPxDrag
                    manualAt = System.currentTimeMillis()
                },
            )
        },
    contentAlignment = Alignment.Center,
) {
    // 行距固定，可见行数由屏幕高度决定（至少 3 行，最多 15 行）。
    // 显示译文时一行是「原句 + 译文」两块，比原来高，行距要跟着放大，
    // 否则相邻两行会叠在一起。
    val hasTrans = showTrans && rows.any { !it.trans.isNullOrBlank() }
    val rowSpan = rowSpacingDp * (if (hasTrans) ARC_ROW_SPACING_TRANS_MUL else 1f)
    val visibleRows = (maxHeight.value / rowSpan).toInt().coerceIn(minSpan * 2 + 1, 25)
    // 上下各显示 span 行；保底 minSpan，行距加大后也不会只剩一两行
    val span = (visibleRows / 2).coerceAtLeast(minSpan)
    // 圆心半径由「最外侧行的倾斜角」反推，弧的弯曲程度保持稳定
    val tiltRad = ARC_MAX_TILT_DEG * PI_F / 180f
    // 圆心再按倍数拉远：越远弧越平缓，歌词横向铺得更开
    val rDp = (span * rowSpan / tiltRad * radiusBoost).coerceAtLeast(maxHeight.value * 0.5f)
    // 圆心角由间距 / 半径推出（弧长 s = r·θ），几何自洽
    val stepRad = rowSpan / rDp
    // 半径换算成像素：offset 用的是像素，之前直接拿 dp 数值当像素用，
    // 在高密度屏上实际半径只有设计的 1/density，弧会比预期弯得多
    val rPx = with(density) { rDp.dp.toPx() }
    val maxWPx = with(density) { maxWidth.toPx() }
    // 行宽固定：宽度随文字长短变化的话，各行左端就会参差，
    // 圆盘看着不圆。定宽之后所有行的左端都在同一条弧上。
    val lineWPx = maxWPx * 0.78f
    // 弧的横向位移上限。旋转是绕左端转的，横向不会向外扩张，
    // 所以只要「行宽的一半 + 最大位移」不超过容器的一半，就不会出屏：
    // 以前位移没有上限，外侧行被推到屏幕外，看着就是「歌词超出屏幕」。
    val maxShiftPx = ((maxWPx - lineWPx) / 2f).coerceAtLeast(0f)
    val shiftPx = ((rPx * (1 - cos(span * stepRad))) / 2f).coerceAtMost(maxShiftPx)
    val lineW = with(density) { lineWPx.toDp() }
    // 多渲染一行作缓冲：让最外侧的行在透明度已经衰减到 0 之后
    // 才被移出渲染范围，进出就不会「啪」地出现或消失
    val edge = span + 1
    val from = (cur - edge).toInt().coerceAtLeast(0)
    val to = (cur + edge).toInt().coerceAtMost(rows.lastIndex)
    for (i in from..to) {
        val d = i - cur
        val th = d * stepRad
        // 沿弧排列：横向与纵向位移都由半径 r 决定（弧长 s = r·θ 对应的弦向偏移），
        // 每行真正落在半径 r 的圆弧上。
        //
        // 上一版为了「左端对齐」把横向位移改成 0，结果行只沿竖直方向排开、
        // 文字却在转 —— 排列是直线、字是斜的，两者对不上，所以看着很假。
        val x = -rPx * (1 - cos(th)) + shiftPx
        val y = rPx * sin(th)
        // 边缘平滑淡出：用 smoothstep，最外侧处的值与斜率都是 0，
        // 行在边缘进出时不会有突跳（原来是线性再加 0.25 下限，
        // 一行从「不渲染」直接跳到 0.25，所以看着很生硬）
        val t = (abs(d) / span.toFloat()).coerceIn(0f, 1f)
        val fade = 1f - (t * t * (3f - 2f * t))
        val isCur = i == idx
        // 单层结构：承载框和文字是同一个 Box，共用同一个 rotationZ，
        // 所以外框必然跟着文字一起转、两者完全重合（不再是「框正字斜」）。
        //
        // 宽高都不设上限（unbounded）：一旦给了固定高度，这个约束会传给文字，
        // 折行时文字被「量」成一行多高、超出部分不画 —— 这才是歌词被切割的原因。
        //
        // 这一层不挂 clickable：旋转后的矩形纵向跨度远大于行距，
        // 行与行命中框会重叠、点一行跳到另一行。点击改由整块歌词区
        // 统一做几何命中（按纵坐标反解出行号，见下面的点击层）。
        Box(
            Modifier
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                // 定宽：左端对齐，各行左端才落在同一条弧上
                .width(lineW)
                .wrapContentHeight(unbounded = true)
                .graphicsLayer {
                    // 框与文字同一个角度：外框跟着一起转
                    rotationZ = th * 180f / PI_F
                    // 绕左端转，左端落在圆弧上
                    transformOrigin = TransformOrigin(0f, 0.5f)
                    alpha = fade
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            // 一行 = 原句 +（可选）译文。整块共用上面的 rotationZ，
            // 所以译文和原句一样贴合圆弧，不会被斜切。
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            ) {
                Text(
                    zhText(rows[i].text),
                    // 当前句用主题色
                    color = if (isCur) curColor else Color.White.copy(alpha = 0.5f),
                    fontSize = if (isCur) curSp.sp else otherSp.sp,
                    lineHeight = if (isCur) (curSp * 1.5f).sp else (otherSp * 1.5f).sp,
                    // 稍粗：当前句用 ExtraBold，其余行也比常规粗一档
                    fontWeight = if (isCur) FontWeight.ExtraBold else FontWeight.Medium,
                    // 左侧对齐
                    textAlign = TextAlign.Start,
                    // 完整换行显示，不截断、不加省略号（省略号看着也像被切了）
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Clip,
                )
                // 译文：永远不跟着高亮（高亮只属于原句），字号更小、更暗。
                // 点它和点原句一样跳到这一行的时间，也就是「跳到对应原句处」。
                if (showTrans && !rows[i].trans.isNullOrBlank()) {
                }
            }
        }
        }

        // ---------- 点击层 ----------
        // 歌词行本身不带 clickable：旋转后的矩形纵向跨度远大于行距，
        // 行与行的命中框会重叠、点一行会跳到另一行。
        // 改由整块歌词区统一接管点击：把点击的纵坐标反解回行号。
        //   y = r·sin(θ) → θ = asin(y / r) → 行号 = 当前行 + θ / 每行弧度
        // 这样点哪一行就是哪一行，既不会跳错行，也不会有点不到的空隙。
        // pointerInput 只在 rows 变化时重启，lambda 里直接捕获 cur / rPx 会拿到
        // 旧值（播放中 cur 一直在变）。用 rememberUpdatedState 取最新值。
        val curNow by rememberUpdatedState(cur)
        val rPxNow by rememberUpdatedState(rPx)
        val stepNow by rememberUpdatedState(stepRad)
        val spanNow by rememberUpdatedState(span)
        val maxHNow by rememberUpdatedState(maxHeight)
        Box(
            Modifier.fillMaxSize().pointerInput(rows) {
                detectTapGestures { off ->
                    if (rows.isEmpty()) return@detectTapGestures
                    val hPx = with(density) { maxHNow.toPx() }
                    val rel = off.y - hPx / 2
                    val th = asin((rel / rPxNow).coerceIn(-1f, 1f))
                    val d = th / stepNow
                    val hitK = (curNow + d).roundToInt().coerceIn(0, rows.lastIndex)
                    // 淡出到几乎看不见的行不接受点击
                    val tt = (abs(hitK - curNow) / spanNow.toFloat()).coerceIn(0f, 1f)
                    val f = 1f - (tt * tt * (3f - 2f * tt))
                    if (f <= 0.12f) return@detectTapGestures
                    val line = rows[hitK]
                    if (line.timeMs < 0) return@detectTapGestures
                    // 点了就立刻回到跟播：清掉手动偏移，
                    // 位置交给播放进度重新算，避免停在手动位置上跳错行
                    dragOff = 0f
                    scope.launch { animOff.snapTo(0f) }
                    manualAt = 0L
                    onSeek(line.timeMs)
                }
            },
        )
    }
}

/** 从 Context 往上找到 Activity：设置屏幕方向必须拿 Activity，Context 本身没有这个能力 */
private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 全屏按钮：图标用 Canvas 自绘四个角的直角箭头。
 *
 * 图标集里取不到 fullscreen（和 VideoLibrary / Movie 一样会报
 * Unresolved reference），所以照着官方图形自己画。
 * [active] = 当前是全屏，画成向内收的角（表示退出全屏）。
 */
@Composable
fun FullscreenIconButton(
    onClick: () -> Unit,
    active: Boolean = false,
    tint: Color = Color.White,
    size: Dp = PlayerIconSpec.Func,
    hit: Dp = 36.dp,
) {
    Box(Modifier.size(hit).clickScale(true, onClick), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val u = this.size.width / 24f
            val st = Stroke(width = glyphLineWidth(this.size.width))
            // 四个角的直角：向外张开 = 进入全屏，向内收 = 退出全屏
            val o = if (active) 2.6f else 0f
            val l = 6.5f
            val n = 3f + o          // 近端（靠近角）
            val f = 3f + l + o      // 远端
            // 左上
            drawLine(tint, Offset(n * u, f * u), Offset(n * u, n * u), st.width)
            drawLine(tint, Offset(n * u, n * u), Offset(f * u, n * u), st.width)
            // 右上
            drawLine(tint, Offset((24 - f) * u, n * u), Offset((24 - n) * u, n * u), st.width)
            drawLine(tint, Offset((24 - n) * u, n * u), Offset((24 - n) * u, f * u), st.width)
            // 右下
            drawLine(tint, Offset((24 - n) * u, (24 - f) * u), Offset((24 - n) * u, (24 - n) * u), st.width)
            drawLine(tint, Offset((24 - n) * u, (24 - n) * u), Offset((24 - f) * u, (24 - n) * u), st.width)
            // 左下
            drawLine(tint, Offset(f * u, (24 - n) * u), Offset(n * u, (24 - n) * u), st.width)
            drawLine(tint, Offset(n * u, (24 - n) * u), Offset(n * u, (24 - f) * u), st.width)
        }
    }
}

/**
 * MV 整屏播放页。
 *
 * 比例：按视频真实宽高比居中显示，宽高比从 player.videoSize 拿，
 * 拿到之前先用 16:9 占位。
 *
 * 尺寸交给 Compose 算——用 BoxWithConstraints 拿到容器大小后按
 * 「谁先顶到边界就按谁算」求出显示框，再用 Modifier.size 给 AndroidView。
 * 之前是在 update 里改 SurfaceView 的 layoutParams，和 Compose 自己的
 * 布局互相覆盖，所以比例时好时坏；SurfaceView 会把画面铺满整个 surface，
 * surface 的框不对，画面就一定是变形的。
 *
 * 底部有播放 / 暂停 + 进度条 + 倍速（0.5–2），顶部有下载按钮。
 * 倍速只作用于这个视频，和音频播放的倍速分开（两者是不同的 player）。
 */
@Composable
fun VideoScreen(vm: MainViewModel, v: Screen.Video) {
    val ctx = LocalContext.current
    val player = remember(v.url) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(v.url))
            prepare()
            playWhenReady = true
        }
    }
    // 视频真实比例：宽高都为 0 时（还没解析出来）用 16:9
    var ratio by remember { mutableFloatStateOf(16f / 9f) }
    var playing by remember { mutableStateOf(true) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(1f) }
    var speedOpen by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    LaunchedEffect(speed) { player.setPlaybackSpeed(speed) }
    // 全屏时按视频比例决定横屏还是竖屏：
    // 宽 > 高（ratio > 1）用横屏，竖屏视频（多见于手机直拍 MV）用竖屏，
    // 否则横屏全屏会把竖屏视频压成中间一小条。
    // 退出全屏或离开本页都要恢复成「跟随系统」，不然回主界面方向是锁死的。
    val act = LocalContext.current.findActivity()
    LaunchedEffect(full, ratio) {
        act?.requestedOrientation = when {
            !full -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ratio >= 1f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }
    DisposableEffect(Unit) {
        onDispose { act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    DisposableEffect(player) {
        val l = object : androidx.media3.common.Player.Listener {
            override fun onVideoSizeChanged(vs: androidx.media3.common.VideoSize) {
                if (vs.width > 0 && vs.height > 0) ratio = vs.width.toFloat() / vs.height
            }
            override fun onPlayWhenReadyChanged(pwr: Boolean, reason: Int) { playing = pwr }
            override fun onIsPlayingChanged(p: Boolean) { playing = p }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    // 进度：定时读，比逐帧监听省事，300ms 足够顺滑
    LaunchedEffect(player) {
        while (true) {
            pos = player.currentPosition
            dur = player.duration.coerceAtLeast(0L)
            delay(300)
        }
    }
    // 整个画面放进一个 Box：下面的顶栏/底栏要用 Modifier.align 贴边，
    // 而 align 只在 BoxScope 里才有，函数体顶层直接用会解析不到
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val cw = maxWidth
        val ch = maxHeight
        // 容器比视频更宽 -> 上下顶满、左右留黑边；反之左右顶满、上下留黑边
        val wide = cw / ch > ratio
        val boxW = if (wide) ch * ratio else cw
        val boxH = if (wide) ch else cw / ratio
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { c -> SurfaceView(c).also { sv -> player.setVideoSurfaceView(sv) } },
                modifier = Modifier.size(boxW, boxH),
            )
        }
    }
    // 点画面切换播放 / 暂停
    Box(Modifier.fillMaxSize().noRippleClickable {
        playing = !playing
        player.playWhenReady = playing
    })
    // 顶部：关闭 + 标题 + 下载
    Row(
        Modifier
            .fillMaxWidth()
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .height(48.dp)
            .background(Color.Black.copy(alpha = 0.35f))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(Icons.Outlined.Close, "关闭", size = 44.dp, tint = Color.White) {
            if (vm.stack.isNotEmpty()) vm.stack.removeAt(vm.stack.lastIndex)
        }
        HS(8)
        Txt(
            v.title, 15, Modifier.weight(1f),
            color = Color.White, maxLines = 1, weight = FontWeight.Medium,
        )
        if (vm.mvDownloading) {
            Txt(
                if (vm.mvDownloadProgress >= 0f) "下载中 ${(vm.mvDownloadProgress * 100).toInt()}%"
                else "下载中…",
                12, color = Color.White,
            )
        }
        HS(4)
        PIconBtn("download", "下载 MV", size = PlayerIconSpec.Func, tint = Color.White) {
            vm.downloadMv(v)
        }
        HS(4)
        FullscreenIconButton(
            { full = !full }, active = full, tint = Color.White, size = PlayerIconSpec.Func
        )
    }
    // 底部：播放 / 暂停 + 进度条 + 倍速
    Column(
        Modifier
            .fillMaxWidth()
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PIconBtn(
                if (playing) "pause" else "play",
                if (playing) "暂停" else "播放",
                size = PlayerIconSpec.Func, box = 34.dp, tint = Color.White,
            ) {
                playing = !playing
                player.playWhenReady = playing
            }
            HS(8)
            Txt(fmt(pos), 12, color = Color.White, tnum = true)
            HS(4)
            Box(Modifier.weight(1f)) {
                SimpleSeekBar(pos, dur) { player.seekTo(it) }
            }
            HS(4)
            Txt(fmt(dur), 12, color = Color.White, tnum = true)
            HS(4)
            // 倍速：0.5–2
            Box {
                PIconBtn("speed", "倍速", size = PlayerIconSpec.Func, tint = Color.White) { speedOpen = true }
                DropdownMenu(speedOpen, { speedOpen = false }) {
                    listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { sp ->
                        DropdownMenuItem(
                            { Txt(if (sp == 1f) "正常" else "${sp}x", 14) },
                            {
                                speed = sp
                                speedOpen = false
                            },
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
fun LyricsList(vm: MainViewModel) {
    val go = LocalGo.current
    // 用逻辑行：自带翻译的歌词原文与译文并成一行，译文跟着原句走
    val lines = vm.lyricRows
    val idx = vm.lyricRowIndex
    if (lines.isEmpty()) {
        // 还在请求时显示「正在加载」，只有确认拿不到才说「暂无歌词」
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (vm.lyricLoading) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = go.primary,
                        modifier = Modifier.size(14.dp), strokeWidth = 2.dp,
                    )
                    HS(8)
                    Txt("正在加载歌词…", 14, color = go.muted)
                }
            } else {
                NoLyricsHint({ vm.reloadLyric() }, 14, go.muted)
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val half = maxHeight / 2
        val st = rememberLazyListState()
        var lastManual by remember { mutableLongStateOf(0L) }
        var auto by remember { mutableStateOf(false) }
        LaunchedEffect(st) {
            snapshotFlow { st.isScrollInProgress }.collect { if (it && !auto) lastManual = System.currentTimeMillis() }
        }
        // 手动滑动后 3 秒内不自动居中
        LaunchedEffect(idx, lines) {
            if (idx >= 0 && System.currentTimeMillis() - lastManual > 3000) {
                auto = true
                try { st.animateScrollToItem(idx) } finally { auto = false }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = st,
            contentPadding = PaddingValues(vertical = half),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            itemsIndexed(lines) { i, l ->
                val cur = i == idx
                val size = if (cur) 19 else 17
                Column(
                    Modifier.fillMaxWidth()
                        // 点整块（含译文）都跳到这一行的时间，也就是「跳到对应原句处」
                        .clickable(enabled = l.timeMs >= 0) { vm.seekTo(l.timeMs) }
                        .padding(horizontal = 24.dp, vertical = 4.dp),
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                ) {
                    Text(
                        zhText(l.text),
                        color = if (cur) go.primary else go.muted,
                        fontSize = size.sp,
                        lineHeight = (size * 1.8f).sp,
                        fontWeight = if (cur) FontWeight.Bold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                    )
                    // 译文：不跟着高亮，字号更小、更暗
                    if (vm.showTrans && !l.trans.isNullOrBlank()) {
                    }
                }
            }
        }
    }
}

@Composable
fun LyricsPage(vm: MainViewModel) {
    val go = LocalGo.current
    val s = vm.currentSong
    // 优先读已落盘的封面缓存，避免大图再走一次网络
    val bgModel = remember(s?.coverUrl) {
        imageModel(ImageCache.cached(s?.coverUrl) ?: s?.coverUrl)
    }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { } }) {
        if (bgModel != null) {
            AsyncImage(
                bgModel, null, Modifier.fillMaxSize().blur(40.dp),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
            )
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
        // 背景铺满到左边缘，只把歌词内容往右推，避开横屏挖孔那一列
        val sideInset = if (isLandscape()) statusBarHeightDp() else 0.dp
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(start = sideInset),
        ) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.Outlined.KeyboardArrowDown, "关闭歌词", size = 44.dp) { vm.showLyrics = false }
                Column(Modifier.weight(1f)) {
                }
            }
            Box(Modifier.weight(1f)) { LyricsList(vm) }
        }
    }
}

// =====================================================================
// 弹层：播放列表 / 加入歌单 / 主题色
// =====================================================================

@Composable
fun QueueSheet(vm: MainViewModel) {
    val go = LocalGo.current
    var confirmClear by remember { mutableStateOf(false) }
    GoSheet({ vm.showQueue = false }) {
        val st = rememberLazyListState()
        val rs = rememberReorderState()
        // 打开播放列表时自动定位到当前播放的歌曲
        LaunchedEffect(Unit) {
            val i = vm.curIndex
            if (i > 0) st.scrollToItem((i - 1).coerceAtLeast(0))
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt("播放列表（${vm.queue.size}）", 16, Modifier.weight(1f), FontWeight.SemiBold)
            // 一键清空：保留正在播放的那一首，其余全部移除
            Txt(
                "清空", 13,
                Modifier.clip(RoundedCornerShape(50)).background(go.surfaceHi)
                    .clickable {
                        if (vm.queue.size > 1) confirmClear = true else vm.clearQueue()
                    }.padding(horizontal = 12.dp, vertical = 6.dp),
                color = go.primary,
            )
        }
        LazyColumn(state = st, contentPadding = PaddingValues(bottom = 8.dp)) {
            reorderItems(
                rs, vm.queue, 64.dp,
                onMove = { f, t -> vm.moveQueue(f, t) },
                key = { _, e -> e.ssid },
            ) { i, e, handle ->
                val cur = i == vm.curIndex
                Row(
                    Modifier.fillMaxSize().clickable { vm.playIndex(i) }.padding(start = 4.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(handle.size(40.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.DragHandle, "拖动排序", tint = go.muted)
                    }
                    Cover(e.cover, Modifier.size(48.dp), 8.dp)
                    HS(12)
                    Column(Modifier.weight(1f)) {
                        // 26.12.17：播放列表弹层每行超长跑马灯
                        MarqueeText(e.title, 15, FontWeight.Medium,
                            Modifier.fillMaxWidth(), color = if (cur) go.primary else go.on)
                        MarqueeText(e.artist, 12, FontWeight.Normal,
                            Modifier.fillMaxWidth(), color = go.muted)
                    }
                    IconBtn(Icons.Outlined.Close, "从队列移除") { vm.removeQueue(i) }
                }
            }
        }
    }

    if (confirmClear) {
        ConfirmDialog("清空播放列表？（保留正在播放的这一首）", { confirmClear = false }) {
            confirmClear = false
            vm.clearQueue()
        }
    }
}

@Composable
fun PickSheet(vm: MainViewModel, req: PickRequest) {
    val go = LocalGo.current
    var creating by remember { mutableStateOf(false) }
    val close = { vm.pickReq = null }
    GoSheet(close) {
        Txt("加入歌单", 16, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), FontWeight.SemiBold)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).clickable { creating = true }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Add, null, tint = go.primary, modifier = Modifier.size(22.dp))
                HS(12)
                Txt("新建歌单", 15, color = go.primary, weight = FontWeight.Medium)
            }
            vm.playlists.forEach { p ->
                val songs = remember(p.songs, vm.songs) { vm.songsByIds(p.songs) }
                GroupRow(
                    p.name, "${songs.size} 首", p.cover ?: songs.firstNotNullOfOrNull { it.coverUrl },
                    onClick = { vm.addToPlaylist(p.id, req.ssids); close() },
                    onAdd = null,
                )
            }
        }
    }
    if (creating) {
        NameDialog("新建歌单", req.name, { creating = false }) {
            vm.createPlaylist(it, req.ssids, req.cover)
            vm.toast("已新建并加入歌单")
            creating = false
            close()
        }
    }
}

/** 底部标签编号：首页放正中间 */
const val TAB_SONGS = 0
const val TAB_ALBUMS = 1
const val TAB_HOME = 2
const val TAB_ARTISTS = 3
const val TAB_PLAYLISTS = 4


@Composable
fun SettingsSheet(vm: MainViewModel) {
    val go = LocalGo.current
    var hex by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val presets = listOf(
        0xFFFA233B, 0xFFD0BCFF, 0xFFFF8A80, 0xFFFFB74D, 0xFFFFF176,
        0xFF81C784, 0xFF4DD0E1, 0xFF64B5F6, 0xFFF48FB1,
    ).map { Color(it) }
    // 打开设置页时读一次当前状态（从系统电池设置返回由 Activity 的 onResume 负责刷新）
    LaunchedEffect(Unit) {
        vm.refreshBatteryExempt()
        vm.refreshDevLogInfo()
    }
    GoSheet({ vm.showSettings = false }, "设置") {
        // 26.12.2：设置页背景与顶部标题栏同色（go.surface），不再用分组灰/播放器黑
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .background(go.surface)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            // ---------- 外观（26.11.42） ----------
            IosSectionTitle("外观")
            VS(8)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(go.surface).padding(4.dp),
            ) {
                listOf("亮色", "暗色", "自动").forEachIndexed { i, label ->
                    Txt(
                        label, 13,
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                            .background(if (vm.themeMode == i) go.primary else Color.Transparent)
                            .clickable { vm.chooseThemeMode(i) }
                            .padding(vertical = 8.dp),
                        color = if (vm.themeMode == i) OnPrimary else go.on,
                        align = TextAlign.Center,
                    )
                }
            }
            VS(16)

            // ---------- 视频录制 ----------
            IosSectionTitle("视频录制")
            VS(8)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(go.surface)
                    .clickable { vm.showRecHistory = true }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Txt("录制列表", 14, weight = FontWeight.Medium)
                }
                Txt("查看", 13, color = go.primary)
            }
            VS(16)

            // ---------- 后台播放 ----------
            IosSectionTitle("后台播放")
            VS(8)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (vm.batteryExempt) go.surfaceHi else go.primary.copy(alpha = 0.12f))
                    .clickable { vm.openBatterySettings() }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Txt("电池优化白名单", 14, weight = FontWeight.Medium)
                }
                Txt(if (vm.batteryExempt) "✓" else "去设置", 13, color = if (vm.batteryExempt) go.primary else go.primary)
            }
            VS(8)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(go.surface)
                    .clickable { vm.openAppDetails() }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt("去设置", 13, color = go.primary)
            }
            VS(16)

            // ---------- 连接 ----------
            IosSectionTitle("连接")
            VS(8)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (vm.offline) Icons.Outlined.CloudOff else Icons.Outlined.CloudQueue,
                    null, tint = if (vm.offline) go.muted else go.primary, modifier = Modifier.size(20.dp),
                )
                HS(8)
                GoButton("刷新网络", primary = vm.offline) { vm.refreshOffline() }
            }
            VS(16)

            // ---------- 26.12.32：线路自动选择 ----------
            IosSectionTitle("线路")
            VS(8)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(go.surface)
                    .clickable { vm.chooseRouteAuto(!vm.routeAuto) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Txt("自动选择最快线路", 14, weight = FontWeight.Medium)
                    Txt(
                        vm.routeHost + if (vm.routeProbing) " · 测速中" else "",
                        12, color = go.muted,
                    )
                }
                Switch(
                    checked = vm.routeAuto,
                    onCheckedChange = { vm.chooseRouteAuto(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = OnPrimary,
                        checkedTrackColor = go.primary,
                        uncheckedThumbColor = go.muted,
                        uncheckedTrackColor = go.surfaceHi,
                    ),
                )
            }
            VS(8)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RouteManager.ROUTES.forEachIndexed { i, u ->
                    val host = u.removePrefix("https://").removePrefix("http://").trimEnd('/')
                    val sel = !vm.routeAuto && vm.routeManual == i
                    val ms = vm.routeMs.getOrElse(i) { -1L }
                    val tail = when {
                        vm.routeProbing -> " · …"
                        ms >= 0L -> " · ${ms}ms"
                        else -> ""
                    }
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) go.primary else go.surface)
                            .clickable { vm.chooseRouteManual(i) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Txt("${i + 1}. $host$tail", 12, color = if (sel) OnPrimary else go.on)
                    }
                }
            }
            VS(8)
            GoButton("测试线路") { vm.testRoutes() }
            VS(16)

            // ---------- 网易云曲库 ----------
            IosSectionTitle("网易云曲库")
            VS(8)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(go.surface)
                    .clickable { vm.setNmEnabled(!vm.nmOn) }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Txt("接入网易云曲库", 14, weight = FontWeight.Medium)
                }
                Switch(
                    checked = vm.nmOn,
                    onCheckedChange = { vm.setNmEnabled(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = OnPrimary,
                        checkedTrackColor = go.primary,
                        uncheckedThumbColor = go.muted,
                        uncheckedTrackColor = go.surfaceHi,
                    ),
                )
            }
            if (vm.nmOn) {
                VS(8)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (vm.nmUser.isNullOrBlank()) {
                        GoButton("登录 / 注册", primary = true) { vm.setNmLogin(true) }
                    } else {
                        GoButton("退出") { vm.nmLogout() }
                    }
                }
            }
            VS(16)

            // ---------- 后台播放 ----------
            IosSectionTitle("后台播放")
            VS(8)
            VS(8)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    FOCUS_NORMAL to "允许被打断",
                    FOCUS_CALL_ONLY to "仅通话暂停",
                    FOCUS_ALWAYS to "始终播放",
                ).forEach { (m, label) ->
                    GoButton(label, primary = vm.playFocus == m) { vm.updateFocus(m) }
                }
            }
            VS(16)

            // ---------- 主题色 ----------
            IosSectionTitle("主题色")
            VS(12)
            GoButton("跟随封面", primary = vm.fixedTheme == null) { vm.setTheme(null) }
            VS(12)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                presets.forEach { c ->
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(c)
                            .clickable { vm.setTheme(c) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (vm.fixedTheme == c) {
                            Icon(Icons.Outlined.MusicNote, "当前主题色", tint = OnPrimary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
            VS(16)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SearchField(hex, { hex = it }, "", showIcon = false) }
                HS(8)
                GoButton("应用") {
                    val t = if (hex.startsWith("#")) hex else "#$hex"
                    runCatching { Color(android.graphics.Color.parseColor(t)) }
                        .onSuccess { vm.setTheme(it) }
                        .onFailure { vm.toast("颜色格式不正确") }
                }
            }
            VS(16)

            // ---------- 下载 ----------
            IosSectionTitle("下载")
            VS(8)
            Txt("${LocalLib.dirText()}", 12, color = go.muted)
            VS(8)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GoButton("已下载 ${vm.downloads.size} 首", icon = Icons.Outlined.Download) { vm.showDownloads = true }
                GoButton("清空下载", icon = Icons.Outlined.Delete) { confirmClear = true }
            }
            VS(16)

            // ---------- 检查更新 ----------
            IosSectionTitle("检查更新")
            VS(8)
            val up = vm.updateInfo
            Txt(
                when {
                    up?.hasUpdate == true -> "发现新版本 ${up.latest}（当前 ${vm.appVersion}）"
                    up != null -> "当前已是最新版本 ${vm.appVersion}"
                    else -> "当前版本 ${vm.appVersion}"
                },
                12, color = if (up?.hasUpdate == true) go.primary else go.muted,
            )
            VS(8)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GoButton(
                    if (vm.updateChecking) "检查中…" else "检查更新",
                    icon = Icons.Outlined.Refresh,
                    enabled = !vm.updateChecking,
                ) { vm.checkUpdate() }
                // 不要求有新版本，随时可查看该版本的完整更新文档
                GoButton("更新说明") { vm.openUpdateNotes() }
                if (up?.hasUpdate == true) {
                    // 与启动时一致：打开同一个全屏更新弹窗
                    GoButton("更新", primary = true, icon = Icons.Outlined.Download) { vm.showUpdate = true }
                }
            }
            VS(8)
            VS(16)

            // ---------- 字体 ----------
            IosSectionTitle("字体")
            VS(8)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FONT_NAMES.forEachIndexed { i, n ->
                    val sel = vm.fontKind == i
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) go.primary else go.surfaceHi)
                            .clickable { vm.chooseFontKind(i) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) { Txt(n, 13, color = if (sel) Color(0xFF1A1A1A) else go.muted) }
                }
            }
            VS(10)
            // 字重：可变字体的 wght 轴，拖动即时生效并保存
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt("字重", 13, color = go.muted)
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(go.surface)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) { Txt(vm.fontWght.toString(), 13, color = go.primary) }
            }
            Slider(
                value = vm.fontWght.toFloat(),
                // 拖动过程中就写入，松手或退出都不会丢
                onValueChange = { vm.chooseFontWght(it.roundToInt()) },
                valueRange = WGHT_MIN.toFloat()..WGHT_MAX.toFloat(),
                steps = (WGHT_MAX - WGHT_MIN) / 10 - 1,
                modifier = Modifier.fillMaxWidth(),
            )
            VS(16)

            // ---------- 歌词排版（26.11.49：与全局字体完全独立） ----------
            IosSectionTitle("歌词排版")
            VS(8)
            VS(10)

            // 字号
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt("字号", 13, color = go.muted)
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(go.surface)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) { Txt("${vm.lyricSize} sp", 13, color = go.primary) }
                Spacer(Modifier.weight(1f))
                GoButton("恢复默认") { vm.resetLyricStyle() }
            }
            Slider(
                value = vm.lyricSize.toFloat(),
                onValueChange = { vm.chooseLyricSize(it.roundToInt()) },
                valueRange = LYRIC_SIZE_MIN.toFloat()..LYRIC_SIZE_MAX.toFloat(),
                steps = 0,
                modifier = Modifier.fillMaxWidth(),
            )
            VS(10)

            // 字体
            Txt("字体", 13, color = go.muted)
            VS(6)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LYRIC_FONT_NAMES.forEachIndexed { i, n ->
                    val sel = vm.lyricFont == i
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) go.primary else go.surfaceHi)
                            .clickable { vm.chooseLyricFont(i) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) { Txt(n, 13, color = if (sel) Color(0xFF1A1A1A) else go.muted) }
                }
            }
            VS(10)

            // 字重
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt("字重", 13, color = go.muted)
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(go.surface)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) { Txt(vm.lyricWght.toString(), 13, color = go.primary) }
            }
            Slider(
                value = vm.lyricWght.toFloat(),
                onValueChange = { vm.chooseLyricWght(it.roundToInt()) },
                valueRange = LYRIC_WGHT_MIN.toFloat()..LYRIC_WGHT_MAX.toFloat(),
                steps = (LYRIC_WGHT_MAX - LYRIC_WGHT_MIN) / 50 - 1,
                modifier = Modifier.fillMaxWidth(),
            )
            VS(10)

            // 26.12.13：行距自动（随字号等比放大）/ 手动
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(S("行距"), 13, color = go.muted)
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(go.surface)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) { Txt("${vm.lyricGap.roundToInt()} dp", 13, color = go.primary) }
                Spacer(Modifier.weight(1f))
                listOf(0 to S("自动"), 1 to S("手动")).forEach { (mode, name) ->
                    val sel = vm.lyricGapMode == mode
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) go.primary else go.surfaceHi)
                            .clickable { vm.chooseLyricGapMode(mode) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) { Txt(name, 13, color = if (sel) Color(0xFF1A1A1A) else go.muted) }
                    Spacer(Modifier.width(6.dp))
                }
            }
            VS(6)
            if (vm.lyricGapMode == 1) {
                Slider(
                    value = vm.lyricGapDp.toFloat(),
                    onValueChange = { vm.chooseLyricGapDp(it.roundToInt()) },
                    valueRange = LYRIC_GAP_MIN_DP.toFloat()..LYRIC_GAP_MAX_DP.toFloat(),
                    steps = 0,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            VS(16)

            // ---------- 语言（26.11.101 取代简繁转换） ----------
            IosSectionTitle("语言")
            VS(8)
            VS(8)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val opts = listOf("" to S("跟随设备")) +
                    Lang.values().map { it.tag to it.native }
                opts.forEach { (tag, native) ->
                    val sel = vm.appLang == tag
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) go.primary else go.surface)
                            .clickable { vm.chooseAppLang(tag) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Txt(native, 13, color = if (sel) OnPrimary else go.on)
                    }
                }
            }
            VS(16)

            // ---------- 存储 ----------
            IosSectionTitle("存储")
            VS(8)
            // 26.12.39：边听边缓存 —— 听过的歌另存到歌曲下载目录，
            // 是正式文件，下面「清除缓存」清不掉；默认关，打开才写。
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(go.surface)
                    .clickable { vm.setListenCache(!vm.listenCacheOn) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Txt("边听边缓存", 14, weight = FontWeight.Medium)
                    Txt(LocalLib.dirText() + LocalLib.AUDIO_DIR, 12, color = go.muted)
                }
                Switch(
                    checked = vm.listenCacheOn,
                    onCheckedChange = { vm.setListenCache(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = OnPrimary,
                        checkedTrackColor = go.primary,
                        uncheckedThumbColor = go.muted,
                        uncheckedTrackColor = go.surfaceHi,
                    ),
                )
            }
            VS(8)
            // 26.12.43：音频直链并发连接数。只影响 http/https 音频流，
            // 不支持 Range 的源会自动退回单连接，设置随时可改。
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(go.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Txt("音频并发", 14, weight = FontWeight.Medium)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ParallelHttpDataSource.THREAD_CHOICES.forEach { n ->
                        val sel = vm.audioThreadsOn == n
                        Box(
                            Modifier.clip(RoundedCornerShape(50))
                                .background(if (sel) go.primary else go.surfaceHi)
                                .clickable { vm.setAudioThreads(n) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Txt("$n", 12, color = if (sel) OnPrimary else go.on)
                        }
                    }
                }
            }
            VS(8)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(go.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Txt("清除缓存", 14, weight = FontWeight.Medium)
                }
                HS(8)
                GoButton("清除") { vm.clearCache() }
            }
            VS(8)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(go.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HS(8)
                GoButton("清除搜索缓存") { vm.clearSearchCache() }
            }
            VS(8)

            // ---------- 26.12.26：开发者模式（连点「我的」五次后才出现） ----------
            if (vm.devMode) {
                VS(16)
                IosSectionTitle("开发者模式")
                VS(8)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(go.surface)
                        .clickable { vm.setDevLogOn(!vm.devLogEnabled) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Txt("输出网络日志", 14, weight = FontWeight.Medium)
                        Txt("全部 URL / 参数 / 请求头 / 响应正文 → Download/gomusic/log",
                            12, color = go.muted)
                    }
                    Switch(
                        checked = vm.devLogEnabled,
                        onCheckedChange = { vm.setDevLogOn(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = OnPrimary,
                            checkedTrackColor = go.primary,
                            uncheckedThumbColor = go.muted,
                            uncheckedTrackColor = go.surfaceHi,
                        ),
                    )
                }
                VS(8)
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(go.surface).padding(12.dp),
                ) {
                    Txt("目录：${vm.devLogPath.substringBeforeLast('/')}", 12, color = go.muted)
                    Txt("文件：${vm.devLogPath}", 12, color = go.muted)
                    Txt("大小：${vm.devLogSizeText}（单个文件不设上限、不轮转）",
                        12, color = go.muted)
                    Txt("状态：${if (vm.devLogEnabled) "记录中" else "已停止（文件保留）"}",
                        12, color = go.muted)
                }
                VS(8)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GoButton("清空日志") { vm.clearDevLog() }
                    HS(8)
                    GoButton("刷新") { vm.refreshDevLogInfo() }
                    HS(8)
                    GoButton("关闭开发者模式") { vm.setDevModeOn(false) }
                }
                VS(8)
                Txt(
                    "日志含完整 URL、参数、Cookie 与响应正文，可能包含凭据，请勿外传；" +
                        "音频 / 封面 / APK 等二进制流只记 URL 与状态，不把字节写进文本日志。",
                    12, color = go.muted,
                )
                VS(8)
            }
        }
    }
    if (confirmClear) {
        ConfirmDialog("清空全部已下载歌曲？", { confirmClear = false }) {
            confirmClear = false
            vm.clearDownloads()
        }
    }
}

@Composable
fun DownloadsSheet(vm: MainViewModel) {
    val go = LocalGo.current
    val active = vm.downloadTasks.count {
        it.state == MainViewModel.Dl.WAIT || it.state == MainViewModel.Dl.RUNNING
    }
    var tab by remember { mutableStateOf(if (active > 0) 0 else 1) }
    GoSheet({ vm.showDownloads = false }) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DlTab("下载任务 ${vm.downloadTasks.size}", tab == 0, Modifier.weight(1f)) { tab = 0 }
            HS(8)
            DlTab("已下载 ${vm.downloads.size}", tab == 1, Modifier.weight(1f)) { tab = 1 }
        }
        VS(8)
        if (tab == 0) {
            if (vm.downloadTasks.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DlMiniBtn("取消全部") { vm.cancelAllDownloads() }
                    HS(10)
                    DlMiniBtn("清空已结束") { vm.clearFinishedTasks() }
                }
                VS(8)
            }
            if (vm.downloadTasks.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) { Txt("暂无下载任务", 13, color = go.muted) }
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 8.dp)) {
                    items(vm.downloadTasks, key = { it.id }, contentType = { "task" }) { t ->
                        DownloadTaskRow(vm, t)
                    }
                }
            }
        } else {
            if (vm.downloads.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) { Txt("暂无已下载歌曲", 13, color = go.muted) }
            } else {
                // 同一首歌可能下载了多个音质，key 要带上音质才唯一
                val list = remember(vm.downloads) { vm.downloads.sortedByDescending { it.time } }
                LazyColumn(contentPadding = PaddingValues(bottom = 8.dp)) {
                    items(list, key = { "${it.ssid}|${it.quality}" }, contentType = { "dl" }) { rec ->
                        val song = Song(rec.ssid, rec.title, rec.artist, rec.album, rec.cover.ifBlank { null })
                        Row(
                            Modifier.fillMaxWidth().height(64.dp)
                                .clickable { vm.playSongs(listOf(song), 0) }
                                .padding(start = 16.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Cover(song.coverUrl, Modifier.size(48.dp), 8.dp)
                            HS(12)
                            Column(Modifier.weight(1f)) {
                                Txt(rec.title, 15, weight = FontWeight.Medium, maxLines = 1)
                                Txt(
                                    "${rec.artist} · ${rec.album} · ${qualityLabel(rec.quality)}",
                                    12, color = go.muted, maxLines = 1,
                                )
                            }
                            IconBtn(Icons.Outlined.Refresh, "重新下载") { vm.redownloadQuality(rec) }
                            IconBtn(Icons.Outlined.Delete, "删除这个音质") { vm.deleteDownloadQuality(rec) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DlTab(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val go = LocalGo.current
    Box(
        modifier.clip(RoundedCornerShape(10.dp))
            .background(if (on) go.primary else go.surfaceHi)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, 13, color = if (on) OnPrimary else go.muted) }
}

@Composable
private fun DlMiniBtn(text: String, onClick: () -> Unit) {
    val go = LocalGo.current
    Box(
        Modifier.clip(RoundedCornerShape(9.dp)).background(go.surfaceHi)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) { Txt(text, 12, color = go.primary) }
}

@Composable
private fun DownloadTaskRow(vm: MainViewModel, t: MainViewModel.DownloadTask) {
    val go = LocalGo.current
    val stateText = when (t.state) {
        MainViewModel.Dl.WAIT -> "等待中"
        MainViewModel.Dl.RUNNING -> if (t.size > 0)
            "${Noti.size(t.done)} / ${Noti.size(t.size)} · ${Noti.speed(t.bps)}" else "准备中"
        MainViewModel.Dl.DONE -> "已完成"
        MainViewModel.Dl.FAIL -> "失败 ${t.error.take(24)}"
        else -> "已取消"
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt(t.song.title, 14, weight = FontWeight.Medium, maxLines = 1)
                Txt("${qualityLabel(t.quality)} · $stateText", 12, color = go.muted, maxLines = 1)
            }
            when (t.state) {
                MainViewModel.Dl.WAIT, MainViewModel.Dl.RUNNING ->
                    DlMiniBtn("取消") { vm.cancelDownloadTask(t.id) }
                MainViewModel.Dl.FAIL, MainViewModel.Dl.CANCEL -> {
                    DlMiniBtn("重试") { vm.retryDownloadTask(t.id) }
                    HS(6)
                    DlMiniBtn("移除") { vm.removeDownloadTask(t.id) }
                }
                MainViewModel.Dl.DONE -> DlMiniBtn("移除") { vm.removeDownloadTask(t.id) }
            }
        }
        if (t.state == MainViewModel.Dl.RUNNING && t.size > 0) {
            VS(6)
            LinearProgressIndicator(
                progress = (t.done.toFloat() / t.size).coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                color = go.primary,
                trackColor = go.surfaceHi,
            )
        }
    }
}

/**
 * 3D 环绕按钮：改用统一图标包的 surround 蒙版；开启时用主题主色。
 */
@Composable
fun SurroundIconButton(
    onClick: () -> Unit,
    size: Dp = PlayerIconSpec.Func,
    hit: Dp = 36.dp,
    active: Boolean = false,
    tint: Color = Color.White,
) {
    val c = if (active) LocalGo.current.primary else tint
    PIconBtn("surround", "3D 环绕", size = size, minHit = hit, tint = c, onClick = onClick)
}

/**
 * 3D 环绕设置：开关 + 强度，不使用均衡器频段增益。
 *
 * 内容四周留白并整体可滚：之前 Column 直接铺满 GoSheet，标题、开关、
 * 强度按钮全贴着屏幕边缘，看着像没排过版。边距与均衡器面板同一套规格，
 * 底部再留一点余量；小屏或大字号下能滚到底，也不会被导航栏盖住。
 */
@Composable
fun SurroundSheet(vm: MainViewModel) {
    val go = LocalGo.current
    GoSheet({ vm.showSurround = false }) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding(),
        ) {
            HigSectionTitle("3D 环绕", go)
            Spacer(Modifier.height(10.dp))
            Spacer(Modifier.height(16.dp))
            GoButton(
                if (vm.surroundOn) "关闭环绕" else "开启环绕",
                modifier = Modifier.fillMaxWidth().height(44.dp),
            ) { vm.setSurround(!vm.surroundOn) }
            Spacer(Modifier.height(14.dp))
            Txt("强度 ${(vm.surroundStrength * 100).toInt()}%", 13, color = go.on)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                listOf(0.3f to "弱", 0.55f to "中", 0.85f to "强").forEach { (v, label) ->
                    GoButton(label, modifier = Modifier.weight(1f)) {
                        vm.setSurround(vm.surroundOn, v)
                    }
                    Spacer(Modifier.width(8.dp))
                }
            }
            Spacer(Modifier.height(14.dp))
            Spacer(Modifier.height(10.dp))
        }
    }
}

/**
 * 歌词为空时的占位：点一下重新加载。
 *
 * 之前「暂无歌词」只是纯文本，加载失败 / 超时后没有任何重试入口，
 * 只能切走再切回来。现在整块（含「点击重试」小字）都可点，
 * 触发 vm.reloadLyric() 清掉失败态并再取一次；重试期间由
 * lyricLoading 驱动原有的「正在加载歌词…」状态，不会重复发请求。
 */
@Composable
fun NoLyricsHint(
    onRetry: () -> Unit,
    size: Int = 14,
    color: Color = Color.White.copy(alpha = 0.55f),
) {
    Column(
        Modifier.clickable { onRetry() }.padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Txt("暂无歌词", size, color = color)
        VS(6)
        Txt("点击重试", 11, color = color.copy(alpha = color.alpha * 0.8f))
    }
}
