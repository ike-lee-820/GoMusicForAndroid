package de.myocd.gomusic

import android.net.Uri

/**
 * 26.12.39：资料库「只收音频」的统一判定。
 *
 * 以前 LocalLibrary / LocalAudio 各有一份 AUDIO_EXT，里面混进了 `mp4`、
 * `3gp` 等**视频容器**：全盘扫描按扩展名收文件，MediaMetadataRetriever
 * 又能从 mp4 里读出标题/封面，于是视频被当成一首歌进了资料库。
 * 另外资料库导入 SAF 带了 `application/octet-stream`，文件选择器里
 * 选到视频也不会被拦。
 *
 * 这里收成一处：
 *  - [AUDIO_EXT] 只放真正的音频容器，[VIDEO_EXT] 硬排除；
 *  - [isAudioName] 给「按扩展名挑文件」的扫描/导入用（白名单，严格）；
 *  - [isVideoRef] 给「已经存在的 Uri / 缓存条目」用（黑名单，保守），
 *    content://media/.../123 这种没有扩展名的系统音频 id 一律保留，
 *    不会因为误判把正常歌曲删掉。
 */
object AudioTypes {

    /** 26.12.22 用户点名的 7 种格式全部在内，另兼容常见无损/有损容器 */
    private val AUDIO_EXT = setOf(
        "mp3", "wma", "wav", "ape", "flac", "ogg", "aac",
        "m4a", "m4b", "oga", "opus", "aiff", "aif", "aifc", "dsf", "dff",
        "wv", "tta", "mp2", "mpga", "amr", "mka", "caf", "ac3",
        "au", "snd", "ra", "ram", "adts", "w64", "tak", "mid", "midi",
    )

    /** 明确的视频容器：扫描、导入、缓存回读都要挡掉 */
    private val VIDEO_EXT = setOf(
        "mp4", "m4v", "mov", "mkv", "webm", "avi", "flv", "f4v",
        "wmv", "asf", "mpg", "mpeg", "mpe", "m2v", "ts", "m2ts", "mts",
        "vob", "3gp", "3g2", "rm", "rmvb", "ogv", "ogm", "divx",
        "qt", "dat", "mxf", "gifv", "m1v", "m2p", "vcd", "svcd",
    )

    private fun extOf(name: String?): String {
        if (name.isNullOrBlank()) return ""
        val seg = name.substringAfterLast('/')
            .substringBefore('?').substringBefore('#')
        val d = seg.lastIndexOf('.')
        if (d < 0 || d == seg.lastIndex) return ""
        return seg.substring(d + 1).lowercase().trim()
    }

    /** 名字里是否带扩展名（不带扩展名的 DISPLAY_NAME 不按扩展名拒绝，避免误杀） */
    fun hasExt(name: String?): Boolean = extOf(name).isNotEmpty()

    /** 扩展名能明确识别为视频 */
    fun isVideoName(name: String?): Boolean = extOf(name) in VIDEO_EXT

    /** 严格白名单：用于全盘扫描 / 手动导入挑文件 */
    fun isAudioName(name: String?): Boolean {
        val e = extOf(name)
        return e.isNotEmpty() && e in AUDIO_EXT && e !in VIDEO_EXT
    }

    private fun lastSegment(ref: String?): String? = runCatching {
        Uri.parse(ref.orEmpty()).lastPathSegment
    }.getOrNull()

    /**
     * 保守黑名单：只要能从 Uri / 显示名里认出视频扩展就拒绝。
     * 认不出（content:// 数字 id、无扩展名文件名）一律放行，避免误删正常歌曲。
     */
    fun isVideoRef(ref: String?, hint: String? = null): Boolean {
        if (ref.isNullOrBlank() && hint.isNullOrBlank()) return false
        return listOfNotNull(hint, lastSegment(ref), ref).any { isVideoName(it) }
    }
}
