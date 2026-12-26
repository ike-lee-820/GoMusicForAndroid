package de.myocd.gomusic

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** 后台播放被打断的策略 */
const val FOCUS_NORMAL = 0   // 默认：可被任何应用打断（系统标准音频焦点）
const val FOCUS_CALL_ONLY = 1 // 除电话外不会被打断
const val FOCUS_ALWAYS = 2    // 不被任何应用打断，强行播放

/** 播放历史上限 */
const val MAX_HISTORY = 10000

/** 歌曲信息快照上限（历史里要能显示歌名/歌手） */
const val MAX_SNAPSHOTS = 2000

/** 歌词翻译缓存的歌曲数上限 */
const val MAX_LYRIC_TRANS = 300

/**
 * 26.11.59：最近搜索的实体记录。
 * 以前只存一串关键词字符串，界面只能画成横排胶囊；改成带类型、封面、
 * 副标题和歌词片段的行记录，才能按 Apple Music 的「最近搜索」列表展示。
 */
@Serializable
data class RecentItem(
    val key: String,
    /** song / artist / album / keyword */
    val kind: String,
    val title: String,
    val subtitle: String = "",
    val cover: String? = null,
    val lyricLine: String = "",
    val ssid: String = "",
    val artist: String = "",
    val nmId: Long = 0,
    val nmKind: String = "",
)

/**
 * 26.11.85：私聊缓存消息。与 NmSocial.ChatMessage 一一对应，
 * 单独定义是为了可序列化（网络模型里带 JsonElement 之类的运行时字段）。
 */
@Serializable
data class CachedChat(
    val id: Long = 0,
    val time: Long = 0,
    val fromSelf: Boolean = false,
    val text: String = "",
    val kind: String = "text",
    val resId: Long = 0,
    val resName: String = "",
    val resCover: String? = null,
    val raw: String = "",
)

/** 每个会话最多缓存的消息数（超出丢最老的，最新的永远保留） */
const val MAX_CHAT_CACHE = 400

/** 26.11.86：会话列表缓存（与 NmSocial.Conversation 对应） */
@Serializable
data class CachedConversation(
    val uid: Long = 0,
    val name: String = "",
    val avatar: String? = null,
    val last: String = "",
    val time: Long = 0,
    val unread: Int = 0,
)

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val songs: List<String> = emptyList(),
    val cover: String? = null,
    /**
     * 关联的网易云歌单 id（0 = 本地自建）。
     * 有了它，同步时才能认出「这个本地歌单对应网易云的哪一张」，
     * 否则每次同步都会新建一份重名的歌单。
     */
    val nmId: Long = 0L,
    /**
     * 26.11.66：云端歌单的原始名字。
     * 与本地歌单重名时，本地展示名会加「云」标签，但回写云端 / 下次同步
     * 识别都要用这个原始名，不能把标签反复叠加，也不能把「云」字传到云端。
     */
    val cloudBase: String? = null,
    /**
     * 26.11.70：云端「收藏 / 订阅的歌单」和「我喜欢的音乐」不属于本人创建，
     * 网易云不允许改名 / 删除 / 加删歌 / 排序 / 换封面。本地仍可随意编辑，
     * 但所有改动不回写云端，免得每次都报失败。
     */
    val cloudReadOnly: Boolean = false,
    /**
     * 云端内容指纹（更新时间 + 歌曲数）。自动同步时指纹没变就跳过重新拉曲目，
     * 避免几十张收藏歌单每次进应用都发一轮请求；手动同步可强制全量。
     */
    val cloudStamp: String? = null,
)

/**
 * 26.12.53：首同步发现的「同名但信息不一致」待决冲突。
 *
 * 进入应用只登记、不弹窗、不改本地也不下载云端那份；等用户**点进该歌单**
 * 再问「保留本地 / 保留网易云 / 共存」。把云端曲目一并存下来，点击时不用
 * 再发一轮请求，也不会因为接口偶发失败把冲突弄丢。
 */
@Serializable
data class PlaylistConflict(
    val localId: String,
    val cloudId: Long,
    val cloudName: String,
    val cloudCover: String? = null,
    val cloudSongs: List<String> = emptyList(),
    val cloudStamp: String? = null,
    val cloudReadOnly: Boolean = false,
)

/** 对应网页端 localStorage：play_counts / user_playlists / play_mode / quality / theme_color */
class Prefs(ctx: Context) {
    private val app = ctx.applicationContext
    private val sp = app.getSharedPreferences("gomusic", Context.MODE_PRIVATE)
    private val json = Http.json

    var playCounts: Map<String, Int>
        get() = runCatching {
            json.decodeFromString<Map<String, Int>>(sp.getString("play_counts", "{}")!!)
        }.getOrDefault(emptyMap())
        set(v) { sp.edit().putString("play_counts", json.encodeToString(v)).apply() }

    var playlists: List<Playlist>
        get() = runCatching {
            json.decodeFromString<List<Playlist>>(sp.getString("user_playlists", "[]")!!)
        }.getOrDefault(emptyList())
        set(v) { sp.edit().putString("user_playlists", json.encodeToString(v)).apply() }

    /**
     * 歌曲信息快照：ssid -> Song。
     * 历史记录里存的是 ssid，网易云歌曲只在搜索结果里存在，
     * 换关键词或清空搜索后就查不到了 —— 存快照保证历史随时能显示。
     */
    var songSnapshots: Map<String, Song>
        get() = runCatching {
            json.decodeFromString<Map<String, Song>>(sp.getString("song_snapshots", "{}")!!)
        }.getOrDefault(emptyMap())
        set(v) {
            // 只保留最近 MAX_SNAPSHOTS 条，避免越积越大
            val trimmed = if (v.size > MAX_SNAPSHOTS) {
                v.entries.sortedByDescending { it.value.title }.take(MAX_SNAPSHOTS).associate { it.key to it.value }
            } else v
            sp.edit().putString("song_snapshots", json.encodeToString(trimmed)).apply()
        }

    // -------------------------------------------------------------------
    // 播放队列快照：服务被系统回收后重建时，靠它把队列和进度找回来
    // -------------------------------------------------------------------
    /**
     * 队列快照（JSON 数组，每项含 ssid / uri / 标题 / 歌手 / 封面）。
     *
     * 前台服务被系统杀掉后 media3 会重建，但新 player 的队列是空的 ——
     * 表现就是「后台放着放着停了，通知也没了」。存一份快照让重建时能复原。
     * 只存轻量元数据，不含音频数据；解析在 [PlaybackService] 里做。
     */
    var lastQueue: String
        get() = sp.getString("last_queue", "") ?: ""
        set(v) { sp.edit().putString("last_queue", v).apply() }

    /** 快照里当前播到第几首 */
    var lastQueueIndex: Int
        get() = sp.getInt("last_queue_index", 0)
        set(v) { sp.edit().putInt("last_queue_index", v).apply() }

    // -------------------------------------------------------------------
    // 26.12.19：无感插入曲库的持久化数据（无任何设置入口）
    // -------------------------------------------------------------------
    /** 26.12.36：index.html 源码里的纯文本 JSON 原文，原样持久化：离线 / 服务重启仍能列出歌曲与歌词 */
    var insertLibRaw: String
        get() = sp.getString("insert_lib_raw", "") ?: ""
        set(v) { sp.edit().putString("insert_lib_raw", v).apply() }

    /** 按 albumId / artistId 在线补出来的专辑名 / 歌手名 / 封面缓存 */
    var insertLibNames: String
        get() = sp.getString("insert_lib_names", "{}") ?: "{}"
        set(v) { sp.edit().putString("insert_lib_names", v).apply() }

    /** 上次成功刷新的时间戳 */
    var insertLibAt: Long
        get() = sp.getLong("insert_lib_at", 0L)
        set(v) { sp.edit().putLong("insert_lib_at", v).apply() }

    /** 快照里的播放位置（毫秒） */
    var lastQueuePos: Long
        get() = sp.getLong("last_queue_pos", 0L)
        set(v) { sp.edit().putLong("last_queue_pos", v).apply() }

    /** [FOCUS_NORMAL] / [FOCUS_CALL_ONLY] / [FOCUS_ALWAYS] */
    var playFocus: Int
        get() = sp.getInt("play_focus", FOCUS_NORMAL)
        set(v) { sp.edit().putInt("play_focus", v).apply() }

    /** 0 列表循环 1 随机 2 单曲循环 */
    var playMode: Int
        get() = sp.getInt("play_mode", 0)
        set(v) { sp.edit().putInt("play_mode", v).apply() }

    var quality: String
        get() = sp.getString("quality", "normal") ?: "normal"
        set(v) { sp.edit().putString("quality", v).apply() }

    /** null = 跟随封面 */
    var themeColor: Int?
        get() = if (sp.contains("theme_color")) sp.getInt("theme_color", 0) else null
        set(v) {
            val e = sp.edit()
            if (v == null) e.remove("theme_color") else e.putInt("theme_color", v)
            e.apply()
        }

    /** 是否接入网易云曲库，默认关闭 */
    var nmEnabled: Boolean
        get() = sp.getBoolean("nm_enabled", false)
        set(v) { sp.edit().putBoolean("nm_enabled", v).apply() }

    /** 网易云登录 cookie */
    var nmCookie: String
        get() = sp.getString("nm_cookie", "") ?: ""
        set(v) { sp.edit().putString("nm_cookie", v).apply() }

    /** 网易云账号昵称，空表示未登录 */
    /** 网易云音质档位：standard / higher / exhigh / lossless，空 = 跟随设置 */
    var nmLevel: String
        get() = sp.getString("nm_level", "")!!
        set(v) { sp.edit().putString("nm_level", v).apply() }

    /** 26.11.101：界面语言 tag，空 = 跟随设备语言 */
    var appLang: String
        get() = sp.getString("app_lang", "") ?: ""
        set(v) { sp.edit().putString("app_lang", v).apply() }

    /**
     * 简繁转换模式：
     * 0 转成简体（默认）/ 1 转成繁体 / 2 仅搜索统一 / 3 不转换
     */
    var zhConvert: Int
        get() = sp.getInt("zh_convert", ZhConvert.TO_SIMPLE)
        set(v) { sp.edit().putInt("zh_convert", v).apply() }

    /**
     * 全局字体：
     * 0 系统字体（默认）/ 1 思源宋体 / 2 思源黑体
     */
    var fontKind: Int
        get() = sp.getInt("font_kind", 0)
        set(v) { sp.edit().putInt("font_kind", v).apply() }

    /**
     * 可变字体的字重（wght 轴）。
     * 思源宋体 wght 250~900、思源黑体 100~900；设置页共用 250~900 滑杆，默认 450。
     */
    var fontWght: Int
        get() = sp.getInt("font_wght", 450).coerceIn(250, 900)
        set(v) { sp.edit().putInt("font_wght", v.coerceIn(250, 900)).apply() }

    // -------------------------------------------------------------------
    // 歌词排版：与全局字体分开，只作用于播放器歌词页
    // -------------------------------------------------------------------
    /** 歌词字号（sp）。默认 26 = 大字歌词登场时的既有值 */
    var lyricSize: Int
        get() = sp.getInt("lyric_size", LYRIC_SIZE_DEFAULT).coerceIn(LYRIC_SIZE_MIN, LYRIC_SIZE_MAX)
        set(v) { sp.edit().putInt("lyric_size", v.coerceIn(LYRIC_SIZE_MIN, LYRIC_SIZE_MAX)).apply() }

    /** 歌词字体：0 跟随全局 / 1 系统 / 2 思源宋体 / 3 思源黑体 */
    var lyricFont: Int
        get() = sp.getInt("lyric_font", LYRIC_FONT_FOLLOW).coerceIn(0, 3)
        set(v) { sp.edit().putInt("lyric_font", v.coerceIn(0, 3)).apply() }

    /** 歌词字重（wght）。默认 700，与录制/全局字重的 450 互不影响 */
    var lyricWght: Int
        get() = sp.getInt("lyric_wght", LYRIC_WGHT_DEFAULT).coerceIn(LYRIC_WGHT_MIN, LYRIC_WGHT_MAX)
        set(v) { sp.edit().putInt("lyric_wght", v.coerceIn(LYRIC_WGHT_MIN, LYRIC_WGHT_MAX)).apply() }

    /** 26.12.13：歌词行距模式 0 = 自动（随字号）/ 1 = 手动 */
    var lyricGapMode: Int
        get() = sp.getInt("lyric_gap_mode", 0).coerceIn(0, 1)
        set(v) { sp.edit().putInt("lyric_gap_mode", v.coerceIn(0, 1)).apply() }

    /** 手动行距 dp */
    var lyricGapDp: Int
        get() = sp.getInt("lyric_gap_dp", LYRIC_GAP_DEFAULT_DP)
            .coerceIn(LYRIC_GAP_MIN_DP, LYRIC_GAP_MAX_DP)
        set(v) {
            sp.edit().putInt("lyric_gap_dp",
                v.coerceIn(LYRIC_GAP_MIN_DP, LYRIC_GAP_MAX_DP)).apply()
        }

    var nmAccount: String
        get() = sp.getString("nm_account", "") ?: ""
        set(v) { sp.edit().putString("nm_account", v).apply() }

    /** 网易云 uid：同步「我的歌单」要用（/user/playlist 需要 uid） */
    var nmUid: Long
        get() = sp.getLong("nm_uid", 0L)
        set(v) { sp.edit().putLong("nm_uid", v).apply() }

    /** 播放历史（最近在前），同时记录本地与网易云，最多 [MAX_HISTORY] 条 */
    var history: List<String>
        get() = runCatching {
            json.decodeFromString<List<String>>(sp.getString("history", "[]")!!)
        }.getOrDefault(emptyList())
        set(v) { sp.edit().putString("history", json.encodeToString(v.take(MAX_HISTORY))).apply() }

    /** 已下载歌曲索引（离线模式的数据来源） */
    var downloads: List<DownloadRecord>
        get() = runCatching {
            json.decodeFromString<List<DownloadRecord>>(sp.getString("downloads", "[]")!!)
        }.getOrDefault(emptyList())
        set(v) { sp.edit().putString("downloads", json.encodeToString(v)).apply() }

    /**
     * 歌词翻译缓存：ssid -> 译文列表（按逻辑行顺序）。
     *
     * 翻过的歌下次打开直接读缓存，不再请求接口。
     * 上限 [MAX_LYRIC_TRANS] 首：整篇译文不小，无限堆积会撑大存储，
     * 超出时丢最旧的（写入顺序即时间顺序）。
     *
     * 存在缓存目录（[AppCache]）而不是 SharedPreferences：
     * 系统「清除缓存」能清干净，也不占用数据目录。
     * 首次读取时把旧 prefs 里的译文迁移过来，老用户已有的译文不会丢。
     */
    var lyricTrans: Map<String, List<String>>
        get() {
            AppCache.readTrans(app)?.let { return it }
            val old = runCatching {
                json.decodeFromString<Map<String, List<String>>>(sp.getString("lyric_trans", "{}")!!)
            }.getOrDefault(emptyMap())
            if (old.isNotEmpty()) {
                AppCache.writeTrans(app, old)
                sp.edit().remove("lyric_trans").apply()
            }
            return old
        }
        set(v) {
            val cut = if (v.size <= MAX_LYRIC_TRANS) v
            else v.entries.drop(v.size - MAX_LYRIC_TRANS).associate { it.key to it.value }
            AppCache.writeTrans(app, cut)
            // 已迁移，prefs 里那份不再维护，避免两边不一致
            if (sp.contains("lyric_trans")) sp.edit().remove("lyric_trans").apply()
        }

    /** 均衡器配置（预设 / 强度 / 自定义 10 段 / A/B / 设备校准） */
    var eqConfig: EqConfig
        get() = runCatching {
            json.decodeFromString<EqConfig>(sp.getString("eq_config", "")!!)
        }.getOrDefault(EQ_FLAT)
        set(v) { sp.edit().putString("eq_config", json.encodeToString(v)).apply() }

    /** 3D 环绕开关与强度（0~1），与均衡器各自独立持久化 */
    var surroundOn: Boolean
        get() = sp.getBoolean("surround_on", false)
        set(v) { sp.edit().putBoolean("surround_on", v).apply() }
    var surroundStrength: Float
        get() = sp.getFloat("surround_strength", 0.55f)
        set(v) { sp.edit().putFloat("surround_strength", v.coerceIn(0f, 1f)).apply() }

    /** 外观：0 亮色 / 1 暗色 / 2 自动（跟随系统）。默认暗色，保持升级前的观感 */
    var themeMode: Int
        get() = sp.getInt("theme_mode", 1)
        set(v) { sp.edit().putInt("theme_mode", v.coerceIn(0, 2)).apply() }

    /** 「我的喜欢」本地集合（ssid）：与网易云「我喜欢的音乐」歌单合并后的结果 */
    var favorites: Set<String>
        get() = runCatching {
            json.decodeFromString<List<String>>(sp.getString("favorites", "[]")!!).toSet()
        }.getOrDefault(emptySet())
        set(v) { sp.edit().putString("favorites", json.encodeToString(v.toList())).apply() }

    /** 26.11.71：网易云「我喜欢的音乐」歌单 id，点星标 / 批量删除时回写云端 */
    var nmLikePid: Long
        get() = sp.getLong("nm_like_pid", 0L)
        set(v) { sp.edit().putLong("nm_like_pid", v).apply() }

    /**
     * 26.11.74：本地已从「我的喜欢」删掉、但还没确认从网易云「我喜欢的音乐」
     * 删成功的歌曲 ssid。
     *
     * 没登录 / 没同步出 pid / 接口失败时先记在这里，同步重放后再清除；
     * 同步合并云端红心时必须把这批排除，否则「本地删了、云端还在」会
     * 在下一次同步又并回本地，而且被当成新歌重新上传，永远删不掉。
     */
    var pendingUnlike: Set<String>
        get() = runCatching {
            json.decodeFromString<List<String>>(sp.getString("pending_unlike", "[]")!!).toSet()
        }.getOrDefault(emptySet())
        set(v) { sp.edit().putString("pending_unlike", json.encodeToString(v.toList())).apply() }

    /**
     * 26.11.73：用户手动删掉的云端歌单 id。
     *
     * 云端删除 / 取消收藏偶发失败时，下次同步仍会返回这张歌单，
     * 若不屏蔽就会被重新下载回来，看起来像「删了又回来」。
     * 同步时按云端实际返回做清理：云端已消失的 id 自动移出黑名单，
     * 以后用户在网页端重新收藏还能正常同步。
     */
    var nmDeletedPids: Set<String>
        get() = runCatching {
            json.decodeFromString<List<String>>(sp.getString("nm_deleted_pids", "[]")!!).toSet()
        }.getOrDefault(emptySet())
        set(v) { sp.edit().putString("nm_deleted_pids", json.encodeToString(v.toList())).apply() }

    /**
     * 26.12.32：删除歌单时云端没删成功的 pid 排队重放。
     *
     * 以前删除失败只在 nmDeletedPids 里「屏蔽」，下次同步不再重新下载，
     * 但云端那份始终还在 —— 用户看到的「删除依旧没有同步」就是这个。
     * 每次启动 / 强同步 / 恢复联网时按本地为准重放，成功才出队。
     */
    var nmPendingDeletePids: Set<String>
        get() = runCatching {
            json.decodeFromString<List<String>>(
                sp.getString("nm_pending_delete_pids", "[]")!!
            ).toSet()
        }.getOrDefault(emptySet())
        set(v) {

    /**
     * 26.12.55：本地歌单改动在「未登录 / 离线 / 云端不可写」时没能即时上传，
     * 记下本地歌单 id，恢复联网 / 登录 / 回前台时逐张补传（本地优先）。
     */
    var nmPendingUploadIds: Set<String>
        get() = runCatching {
            json.decodeFromString<Set<String>>(sp.getString("nm_pending_upload_ids", "[]")!!)
        }.getOrDefault(emptySet())
        set(v) { sp.edit().putString("nm_pending_upload_ids", json.encodeToString(v)).apply() }
            sp.edit().putString("nm_pending_delete_pids", json.encodeToString(v.toList())).apply()
        }

    /** 合并指纹：云端歌单更新时间+曲目数 与 本地喜欢集合的组合，没变就跳过自动合并 */
    var nmLikeStamp: String
        get() = sp.getString("nm_like_stamp", "").orEmpty()
        set(v) { sp.edit().putString("nm_like_stamp", v).apply() }

    /**
     * 26.12.53：首次进入应用已经完成过「获取歌单信息 + 同名配对」。
     * 之后除非用户手动同步，不再自动拉云端覆盖本地；一切修改以本地为准，
     * 每处修改即时上传网易云。
     */
    var nmFirstSyncDone: Boolean
        get() = sp.getBoolean("nm_first_sync_done", false)
        set(v) { sp.edit().putBoolean("nm_first_sync_done", v).apply() }

    /** 26.12.53：待用户在点进歌单时决定去留的同名冲突 */
    var nmPendingConflicts: List<PlaylistConflict>
        get() = runCatching {
            json.decodeFromString<List<PlaylistConflict>>(
                sp.getString("nm_pending_conflicts", "[]")!!
            )
        }.getOrDefault(emptyList())
        set(v) { sp.edit().putString("nm_pending_conflicts", json.encodeToString(v)).apply() }

    /** 搜索记录（最近在前），提交时才写，去重后最多 20 条 */
    var searchHistory: List<String>
        get() = runCatching {
            json.decodeFromString<List<String>>(sp.getString("search_history", "[]")!!)
        }.getOrDefault(emptyList())
        set(v) { sp.edit().putString("search_history", json.encodeToString(v.distinct().take(20))).apply() }

    /** 26.11.59：最近搜索实体（歌曲 / 艺人 / 专辑 / 关键词），按 key 去重，最多 20 条 */
    var recentItems: List<RecentItem>
        get() = runCatching {
            json.decodeFromString<List<RecentItem>>(sp.getString("recent_items", "[]")!!)
        }.getOrDefault(emptyList())
        set(v) {
            sp.edit().putString(
                "recent_items",
                json.encodeToString(v.distinctBy { it.key }.take(20)),
            ).apply()
        }

    // ---------- 26.11.85：私聊缓存与已读基线 ----------

    /** 按会话 uid 存的聊天记录；进入会话先读它，不白屏等网络 */
    fun chatCache(uid: Long): List<CachedChat> = runCatching {
        json.decodeFromString<List<CachedChat>>(
            sp.getString("chat_cache_$uid", "[]")!!,
        )
    }.getOrDefault(emptyList())

    fun putChatCache(uid: Long, list: List<CachedChat>) {
try {
        sp.edit().putString(
            "chat_cache_$uid",
            json.encodeToString(list.takeLast(MAX_CHAT_CACHE)),
        ).apply()
} catch (e: Throwable) { Robustness.log("Prefs.putChatCache", e); throw e }
    }

    fun clearChatCache(uid: Long) {
try {
        sp.edit().remove("chat_cache_$uid").apply()
} catch (e: Throwable) { Robustness.log("Prefs.clearChatCache", e); throw e }
    }

    /**
     * 已读基线：打开会话时记下当时最新一条消息的时间。
     * 服务端 /pl/count 与会话 unread 常常不会立刻归零，下次刷新时
     * 用它把「已经看过的那批未读」扣掉，红点不会又冒出来。
     * 有新消息（c.time > 基线）时该会话自动恢复提醒。
     */
    var chatReadStamps: Map<String, Long>
        get() = runCatching {
            json.decodeFromString<Map<String, Long>>(
                sp.getString("chat_read_stamps", "{}")!!,
            )
        }.getOrDefault(emptyMap())
        set(v) {
            sp.edit().putString("chat_read_stamps", json.encodeToString(v)).apply()
        }


    // ---------- 26.11.86：会话列表缓存 ----------

    /** 进入社交页先读缓存，网络回来只合并新增/更新，不整体清空 */
    /** 26.11.90：电台全量缓存。48 小时内进电台页直接用缓存，不再刷新 */
    companion object { const val RADIO_CACHE_TTL = 48L * 60 * 60 * 1000 }

    var radioCache: Map<String, RadioCacheEntry>
        get() = runCatching {
            json.decodeFromString<Map<String, RadioCacheEntry>>(
                sp.getString("radio_cache_v1", "{}")!!,
            )
        }.getOrDefault(emptyMap())
        set(v) {
            sp.edit().putString("radio_cache_v1", json.encodeToString(v)).apply()
        }

    var radioCacheAt: Long
        get() = sp.getLong("radio_cache_at_v1", 0L)
        set(v) { sp.edit().putLong("radio_cache_at_v1", v).apply() }

    fun radioCacheFresh(at: Long = radioCacheAt): Boolean =
        at > 0L && System.currentTimeMillis() - at < RADIO_CACHE_TTL

    fun chatListCache(): List<CachedConversation> = runCatching {
        json.decodeFromString<List<CachedConversation>>(
            sp.getString("chat_list_cache", "[]")!!,
        )
    }.getOrDefault(emptyList())

    // ---------- 26.12.2：用户手动导入的本地音频（SAF Uri，重启后仍有效） ----------

    /** 手动导入的音频 Uri；导入时已 takePersistableUriPermission */
    var libraryUris: Set<String>
        get() = sp.getStringSet("library_uris_v1", emptySet()) ?: emptySet()
        set(v) { sp.edit().putStringSet("library_uris_v1", v).apply() }

    /** 26.12.9：用户从资料库移除的 audioUri；重扫 / 重启都不会再出现 */
    var libraryHidden: Set<String>
        get() = sp.getStringSet("library_hidden_v1", emptySet()) ?: emptySet()
        set(v) { sp.edit().putStringSet("library_hidden_v1", v).apply() }

    fun putChatListCache(list: List<CachedConversation>) {
try {
        sp.edit().putString(
            "chat_list_cache",
            json.encodeToString(list.distinctBy { it.uid }.take(200)),
        ).apply()
} catch (e: Throwable) { Robustness.log("Prefs.putChatListCache", e); throw e }
    }


    // ---------- 26.12.32：线路自动选择 ----------
    /** 自动选择最快线路；关闭后使用 routeManual */
    var routeAuto: Boolean
        get() = sp.getBoolean("route_auto", true)
        set(v) { sp.edit().putBoolean("route_auto", v).apply() }

    /** 手动指定的线路序号，默认 1 = 线路② */
    var routeManual: Int
        get() = sp.getInt("route_manual", 1)
        set(v) { sp.edit().putInt("route_manual", v).apply() }

    // ---------- 26.12.39：边听边缓存（另存到歌曲下载目录） ----------
    /**
     * 播放时把「整首当前 + 整首下一首」**另存为** Download/GoMusic/音乐/
     * 里的单文件（元信息内嵌），并登记进下载记录。
     *
     * 这是用户可见的正式文件，不在 cacheDir，设置里「清除缓存」清不掉；
     * 只有「清空下载」才会删。播放内部 SimpleCache / PreCache 与之无关，
     * 始终常开、仅用于播放加速。
     *
     * 默认 false：功能按「可在设置打开」提供，不擅自往下载目录写文件。
     */
    var listenCache: Boolean
        get() = sp.getBoolean("listen_cache_v1", false)
        set(v) { sp.edit().putBoolean("listen_cache_v1", v).apply() }

    /**
     * 26.12.43：音频直链并发分段读取的连接数。默认 6，可选 4/6/8/12。
     * 只影响 http/https 音频流，接口请求的线程池不在这里。
     */
    var audioThreads: Int
        get() = sp.getInt("audio_threads_v1", ParallelHttpDataSource.DEFAULT_THREADS)
            .coerceIn(2, 12)
        set(v) { sp.edit().putInt("audio_threads_v1", v.coerceIn(2, 12)).apply() }

    // ---------- 26.12.26：开发者模式 ----------

    /** 「我的」页连点五次大标题开启；设置里可关闭 */
    var devMode: Boolean
        get() = sp.getBoolean("dev_mode_v1", false)
        set(v) { sp.edit().putBoolean("dev_mode_v1", v).apply() }

    /** 开发者模式内：把全部网络请求/响应写进 Download/gomusic/log */
    var devLogToFile: Boolean
        get() = sp.getBoolean("dev_log_to_file_v1", false)
        set(v) { sp.edit().putBoolean("dev_log_to_file_v1", v).apply() }

    /**
     * 26.12.27 启动自愈：开着日志时置 true，MainActivity.onResume
     * 或启动 8 秒后置 false。若下次冷启动仍为 true，说明上次没活到
     * onResume（启动崩溃），自动把 devLogToFile 关掉，保证这次能打开。
     */
    var devLaunching: Boolean
        get() = sp.getBoolean("dev_launching_v1", false)
        set(v) { sp.edit().putBoolean("dev_launching_v1", v).apply() }

    // ---------- 26.11.87：歌单原始封面（用于「复原封面」） ----------

    /** 歌单 id -> 更换封面之前的原始封面 URL / 本地 uri */
    var playlistOriginalCovers: Map<String, String>
        get() = runCatching {
            json.decodeFromString<Map<String, String>>(
                sp.getString("playlist_original_covers", "{}")!!,
            )
        }.getOrDefault(emptyMap())
        set(v) {
            sp.edit().putString("playlist_original_covers", json.encodeToString(v)).apply()
        }

}

/** 26.11.90：单个电台板块的缓存（空列表也缓存，用于「无回应隐藏板块」） */
@Serializable
data class RadioCacheEntry(
    val ts: Long = 0L,
    val items: List<RadioItem> = emptyList(),
)
