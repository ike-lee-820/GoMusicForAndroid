package de.myocd.gomusic

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 26.11.101：歌手关注 / 相似歌手 / 关注歌手新歌。
 *
 * 全部走项目统一的 [Netease.socialCall]（自动带当前账号 cookie、自动在
 * GET / POST 之间兜底），接口按文档实现：
 *  - /simi/artist?id=                 相似歌手
 *  - /artist/detail/dynamic?id=       歌手详情动态（是否关注、视频数等）
 *  - /user/follow/mixed?scene=1       当前账号关注的歌手
 *  - /follow?id=&t=1                  关注（其它 t 为取消）
 *  - /artist/new/song?limit=&before=  关注歌手新歌（before 传上一页 publishTime）
 */
object ArtistSocial {

    data class ArtistBrief(
        val id: Long = 0,
        val name: String = "",
        val cover: String? = null,
        val followed: Boolean = true,
    )

    data class ArtistDyn(
        val followed: Boolean = false,
        val videoCount: Int = 0,
        val mvCount: Int = 0,
        val albumCount: Int = 0,
    )

    private fun call(path: String, vararg p: Pair<String, String>): JsonObject = runCatching {
        Netease.socialCall(path, false, *p)
    }.getOrDefault(JsonObject(emptyMap()))

    private fun txt(e: JsonElement?, vararg keys: String): String {
        if (e !is JsonObject) return ""
        for (k in keys) {
            val v = e[k] as? JsonPrimitive
            if (v != null && v.isString && v.content.isNotBlank()) return v.content
            if (v != null && !v.isString && v.content.isNotBlank()) return v.content
        }
        return ""
    }

    private fun num(e: JsonElement?, vararg keys: String): Long {
        if (e !is JsonObject) return 0L
        for (k in keys) {
            val c = (e[k] as? JsonPrimitive)?.content ?: continue
            c.toLongOrNull()?.let { return it }
        }
        return 0L
    }

    private fun obj(e: JsonElement?, k: String): JsonObject? =
        (e as? JsonObject)?.get(k) as? JsonObject

    private fun arr(root: JsonObject, vararg keys: String): JsonArray {
        fun find(e: JsonElement?, depth: Int): JsonArray? {
            if (e !is JsonObject || depth > 3) return null
            for (k in keys) {
                val v = e[k]
                if (v is JsonArray) return v
            }
            for ((_, v) in e) {
                if (v is JsonObject) find(v, depth + 1)?.let { return it }
            }
            return null
        }
        return find(root, 0) ?: JsonArray(emptyList())
    }

    private fun cover(e: JsonElement?): String? {
        val u = txt(e, "picUrl", "cover", "img1v1Url", "avatarUrl", "image", "avatar")
        return u.takeIf { it.startsWith("http") }?.let { hdCoverUrl(it, 500) }
    }

    private fun brief(e: JsonElement): ArtistBrief {
        val id = num(e, "id", "artistId", "userId", "uid")
        val name = txt(e, "name", "nickname", "artistName", "userName")
        return ArtistBrief(id, name, cover(e))
    }

    /** 相似歌手 */
    fun similar(id: Long): List<ArtistBrief> {
        if (id <= 0L) return emptyList()
        val r = call("/simi/artist", "id" to id.toString())
        return arr(r, "artists", "list", "data").mapNotNull { brief(it).takeIf { it.id > 0 } }
            .distinctBy { it.id }
    }

    /** 歌手详情动态：是否关注、视频 / MV / 专辑数 */
    fun dynamic(id: Long): ArtistDyn? {
        if (id <= 0L) return null
        val r = call("/artist/detail/dynamic", "id" to id.toString())
        val d = obj(r, "data") ?: r
        if (d.isEmpty() && r.isEmpty()) return null
        val followed = (d["followed"] as? JsonPrimitive)?.content?.let {
            it == "true" || it == "1"
        } ?: (d["isFollow"] as? JsonPrimitive)?.content?.let {
            it == "true" || it == "1"
        } ?: false
        return ArtistDyn(
            followed = followed,
            videoCount = num(d, "videoCount", "videoNum").toInt(),
            mvCount = num(d, "mvCount", "mvNum").toInt(),
            albumCount = num(d, "albumCount", "albumNum").toInt(),
        )
    }

    /** 当前账号关注的歌手（scene=1），返回列表与下一页 cursor */
    fun followedArtists(size: Int = 30, cursor: String = "0"): Pair<List<ArtistBrief>, String> {
        val r = call(
            "/user/follow/mixed",
            "scene" to "1", "size" to size.toString(), "cursor" to cursor,
        )
        val d = obj(r, "data") ?: r
        val next = txt(d, "cursor", "nextCursor").ifBlank { "" }
        val list = arr(r, "list", "follow", "data", "user")
            .mapNotNull { brief(it).takeIf { it.id > 0 } }
        return list to next
    }

    /**
     * 26.12.2：t=1 关注，t=0 取消。
     * 歌手收藏的标准接口是 /artist/sub；部分部署把它映射到 /follow。
     * 两种路径都试，且 POST 优先（关注是写操作，GET 常被引擎拒绝），
     * 响应里没有明确业务错误码时按成功处理，避免「点了没反应」。
     */
    fun follow(id: Long, on: Boolean): Boolean {
        if (id <= 0L) return false
        val p = arrayOf("id" to id.toString(), "t" to if (on) "1" else "0")
        for (path in listOf("/artist/sub", "/follow")) {
            val r = runCatching { Netease.socialCall(path, true, *p) }
                .getOrDefault(JsonObject(emptyMap()))
            val c = (r["code"] as? JsonPrimitive)?.content?.toIntOrNull()
            if (c == 200) return true
            if (c == null && r.isNotEmpty()) return true
            // 有些网关返回 code=0 / 空 body 但操作已生效
            if (c == 0) return true
        }
        return false
    }

    /** 关注歌手新歌，返回歌曲与最后一首的 publishTime（翻页用） */
    fun newSongs(limit: Int = 20, before: Long = 0L): Pair<List<Song>, Long> {
        val p = mutableListOf("limit" to limit.toString())
        if (before > 0L) p.add("before" to before.toString())
        val r = call("/artist/new/song", *p.toTypedArray())
        val d = obj(r, "data") ?: r
        val a = arr(r, "songs", "list", "data")
        var last = 0L
        val songs = a.mapNotNull { e ->
            val id = num(e, "id", "songId")
            if (id <= 0L) return@mapNotNull null
            val name = txt(e, "name", "title")
            val ar = txt(e, "artistsName", "artistName", "artist")
                .ifBlank { txt(obj(e, "artists") ?: e, "name") }
            val al = txt(obj(e, "album"), "name").ifBlank { txt(e, "albumName") }
            val pic = cover(obj(e, "album") ?: e) ?: cover(e)
            val pub = num(e, "publishTime", "publish_time", "time")
            if (pub > 0L) last = pub
            Song(
                ssid = "$NM_PREFIX$id",
                title = name,
                artist = ar,
                album = al,
                coverUrl = pic,
                source = SRC_NETEASE,
                nmId = id,
                nmAlbumId = num(obj(e, "album") ?: e, "id"),
            )
        }
        return songs to (last.takeIf { it > 0 } ?: num(d, "publishTime"))
    }
}
