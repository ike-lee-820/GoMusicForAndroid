package de.myocd.gomusic

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * 26.11.101：界面语言（取代简繁转换）。
 *
 * 文案全部是中文硬编码，且几乎都经过统一组件 `Txt()` / `GoButton()` /
 * `HigSectionTitle()` / `HigPageTitle()` / `GoToast()`。这几个组件的入口
 * 统一调用 [S]，因此切换 [L10n.lang] 这个全局 Compose state 后，整棵组合树
 * 会实时重组，不需要重启 Activity，也不需要逐处改调用点。
 *
 * 繁体中文不另写词条：命中字典时取对应译文，未命中时用内嵌简繁表实时转换。
 * 未收录的长尾提示在非中文语言下保留中文原文（不会崩、不会空）。
 */
enum class Lang(val tag: String, val native: String) {
    EN("en", "English"),
    ZH_CN("zh-CN", "简体中文"),
    ZH_TW("zh-Hant", "繁體中文"),
    FR("fr", "Français"),
    RU("ru", "Русский"),
    ES("es", "Español"),
    AR("ar", "العربية"),
    ;

    /** 阿拉伯语从右向左排版 */
    val rtl: Boolean get() = this == AR

    companion object {
        fun of(tag: String): Lang = entries.firstOrNull { it.tag == tag } ?: fromDevice()

        /** 默认跟随设备语言；设备语言不在支持列表时退回英语 */
        fun fromDevice(): Lang {
            val l = Locale.getDefault().language.lowercase(Locale.ROOT)
            val r = Locale.getDefault().country.uppercase(Locale.ROOT)
            return when (l) {
                "zh" -> if (r == "TW" || r == "HK" || r == "MO" || r == "HANT") ZH_TW else ZH_CN
                "fr" -> FR
                "ru" -> RU
                "es" -> ES
                "ar" -> AR
                "en" -> EN
                else -> EN
            }
        }
    }
}

object L10n {
    /** 全局实时语言。空 tag 表示「跟随设备」 */
    var tag by mutableStateOf("")
    val lang: Lang get() = if (tag.isBlank()) Lang.fromDevice() else Lang.of(tag)

    fun choose(tag: String) { this.tag = tag }

    /** 词条：中文 / English / Français / Русский / Español / العربية */
    private val ROWS: List<Array<String>> = listOf(
        arrayOf("首页", "Home", "Accueil", "Главная", "Inicio", "الرئيسية"),
        arrayOf("主页", "Home", "Accueil", "Главная", "Inicio", "الرئيسية"),
        arrayOf("搜索", "Search", "Rechercher", "Поиск", "Buscar", "بحث"),
        arrayOf("我的", "Library", "Ma bibliothèque", "Моя медиатека", "Mi biblioteca", "مكتبتي"),
        arrayOf("资料库", "Library", "Bibliothèque", "Медиатека", "Biblioteca", "المكتبة"),
        arrayOf("电台", "Radio", "Radio", "Радио", "Radio", "الراديو"),
        arrayOf("社交", "Social", "Social", "Общение", "Social", "التواصل"),
        arrayOf("歌曲", "Songs", "Chansons", "Песни", "Canciones", "الأغاني"),
        arrayOf("专辑", "Albums", "Albums", "Альбомы", "Álbumes", "الألبومات"),
        arrayOf("歌手", "Artists", "Artistes", "Исполнители", "Artistas", "الفنانون"),
        arrayOf("歌单", "Playlists", "Playlists", "Плейлисты", "Listas", "قوائم التشغيل"),
        arrayOf("设置", "Settings", "Réglages", "Настройки", "Ajustes", "الإعدادات"),
        arrayOf("返回", "Back", "Retour", "Назад", "Atrás", "رجوع"),
        arrayOf("关闭", "Close", "Fermer", "Закрыть", "Cerrar", "إغلاق"),
        arrayOf("更多", "More", "Plus", "Ещё", "Más", "المزيد"),
        arrayOf("播放", "Play", "Lire", "Воспроизвести", "Reproducir", "تشغيل"),
        arrayOf("随机播放", "Shuffle", "Lecture aléatoire", "Перемешать", "Aleatorio", "تشغيل عشوائي"),
        arrayOf("播放全部", "Play All", "Tout lire", "Играть всё", "Reproducir todo", "تشغيل الكل"),
        arrayOf("暂停", "Pause", "Pause", "Пауза", "Pausa", "إيقاف مؤقت"),
        arrayOf("下载", "Download", "Télécharger", "Скачать", "Descargar", "تنزيل"),
        arrayOf("下载全部", "Download All", "Tout télécharger", "Скачать всё", "Descargar todo", "تنزيل الكل"),
        arrayOf("分享", "Share", "Partager", "Поделиться", "Compartir", "مشاركة"),
        arrayOf("私聊分享", "Send in Chat", "Envoyer en message", "Отправить в чат", "Enviar por chat", "إرسال في المحادثة"),
        arrayOf("收藏", "Favorite", "Favori", "Избранное", "Favorito", "المفضلة"),
        arrayOf("关注", "Following", "Abonnements", "Подписки", "Siguiendo", "المتابَعون"),
        arrayOf("关注歌手新歌", "New from Followed Artists", "Nouveautés des artistes suivis", "Новое от подписок", "Novedades de artistas seguidos", "جديد الفنانين المتابَعين"),
        arrayOf("每日推荐", "Daily Mix", "Recommandations du jour", "Ежедневные рекомендации", "Recomendaciones diarias", "توصيات اليوم"),
        arrayOf("每日推荐歌单", "Daily Playlists", "Playlists du jour", "Плейлисты дня", "Listas diarias", "قوائم اليوم"),
        arrayOf("历史记录", "Recently Played", "Écoutés récemment", "Недавно прослушано", "Escuchado recientemente", "تم تشغيله مؤخرًا"),
        arrayOf("新歌速递", "New Releases", "Nouveautés", "Новинки", "Novedades", "الإصدارات الجديدة"),
        arrayOf("热门歌手", "Popular Artists", "Artistes populaires", "Популярные исполнители", "Artistas populares", "فنانون مشهورون"),
        arrayOf("最新专辑", "New Albums", "Nouveaux albums", "Новые альбомы", "Álbumes nuevos", "ألبومات جديدة"),
        arrayOf("榜单", "Charts", "Classements", "Чарты", "Listas de éxitos", "قوائم الأكثر استماعًا"),
        arrayOf("网友精选碟", "Featured Playlists", "Sélections de la communauté", "Подборки сообщества", "Selecciones de la comunidad", "اختيارات المجتمع"),
        arrayOf("精品歌单", "Editor's Picks", "Sélection premium", "Премиум-подборки", "Selección premium", "اختيارات مميزة"),
        arrayOf("推荐 MV", "Featured Videos", "Vidéos recommandées", "Рекомендуемые клипы", "Vídeos recomendados", "فيديوهات مقترحة"),
        arrayOf("最新 MV", "New Videos", "Nouvelles vidéos", "Новые клипы", "Vídeos nuevos", "فيديوهات جديدة"),
        arrayOf("热搜", "Trending", "Tendances", "В тренде", "Tendencias", "الأكثر بحثًا"),
        arrayOf("全部", "See All", "Tout voir", "Все", "Ver todo", "عرض الكل"),
        arrayOf("已下载", "Downloaded", "Téléchargés", "Загруженные", "Descargados", "تم تنزيلها"),
        arrayOf("已下载（离线）", "Downloaded (Offline)", "Téléchargés (hors ligne)", "Загруженные (офлайн)", "Descargados (sin conexión)", "تم تنزيلها (دون اتصال)"),
        arrayOf("还没有下载歌曲", "No downloads yet", "Aucun téléchargement", "Нет загрузок", "Aún no hay descargas", "لا توجد تنزيلات"),
        arrayOf("外观", "Appearance", "Apparence", "Оформление", "Apariencia", "المظهر"),
        arrayOf("主题色", "Accent Color", "Couleur d'accent", "Акцентный цвет", "Color de acento", "لون التمييز"),
        arrayOf("语言", "Language", "Langue", "Язык", "Idioma", "اللغة"),
        arrayOf("跟随设备", "Follow device", "Suivre l'appareil", "Как на устройстве", "Según el dispositivo", "حسب الجهاز"),
        arrayOf("存储", "Storage", "Stockage", "Хранилище", "Almacenamiento", "التخزين"),
        arrayOf("清除缓存", "Clear Cache", "Vider le cache", "Очистить кэш", "Borrar caché", "مسح الذاكرة المؤقتة"),
        arrayOf("清除搜索缓存", "Clear Search Cache", "Vider le cache de recherche", "Очистить кэш поиска", "Borrar caché de búsqueda", "مسح ذاكرة البحث"),
        arrayOf("清除", "Clear", "Effacer", "Очистить", "Borrar", "مسح"),
        arrayOf("连接", "Connection", "Connexion", "Подключение", "Conexión", "الاتصال"),
        arrayOf("网易云曲库", "NetEase Cloud", "Bibliothèque NetEase", "Библиотека NetEase", "Biblioteca NetEase", "مكتبة NetEase"),
        arrayOf("后台播放", "Background Playback", "Lecture en arrière-plan", "Фоновое воспроизведение", "Reproducción en segundo plano", "التشغيل في الخلفية"),
        arrayOf("音频", "Audio", "Audio", "Аудио", "Audio", "الصوت"),
        arrayOf("音频质量", "Audio Quality", "Qualité audio", "Качество звука", "Calidad de audio", "جودة الصوت"),
        arrayOf("均衡器", "Equalizer", "Égaliseur", "Эквалайзер", "Ecualizador", "معادل الصوت"),
        arrayOf("音量平衡", "Volume Balance", "Équilibrage du volume", "Баланс громкости", "Equilibrio de volumen", "موازنة الصوت"),
        arrayOf("交叉渐入渐出", "Crossfade", "Fondu enchaîné", "Плавный переход", "Crossfade", "التلاشي المتقاطع"),
        arrayOf("下载选项", "Downloads", "Téléchargements", "Загрузки", "Descargas", "خيارات التنزيل"),
        arrayOf("已下载的音乐", "Downloaded Music", "Musique téléchargée", "Загруженная музыка", "Música descargada", "الموسيقى المنزّلة"),
        arrayOf("设备储存空间", "Device Storage", "Stockage de l'appareil", "Память устройства", "Almacenamiento del dispositivo", "مساحة الجهاز"),
        arrayOf("资料库分组", "Group By", "Regrouper par", "Группировать по", "Agrupar por", "التجميع حسب"),
        arrayOf("按歌手", "By Artist", "Par artiste", "По исполнителю", "Por artista", "حسب الفنان"),
        arrayOf("按专辑", "By Album", "Par album", "По альбому", "Por álbum", "حسب الألبوم"),
        arrayOf("全部歌曲", "All Songs", "Toutes les chansons", "Все песни", "Todas las canciones", "كل الأغاني"),
        arrayOf("未知", "Unknown", "Inconnu", "Неизвестно", "Desconocido", "غير معروف"),
        arrayOf("未知歌手", "Unknown Artist", "Artiste inconnu", "Неизвестный исполнитель", "Artista desconocido", "فنان غير معروف"),
        arrayOf("未知专辑", "Unknown Album", "Album inconnu", "Неизвестный альбом", "Álbum desconocido", "ألبوم غير معروف"),
        arrayOf("全选", "Select All", "Tout sélectionner", "Выбрать всё", "Seleccionar todo", "تحديد الكل"),
        arrayOf("取消选择", "Deselect All", "Tout désélectionner", "Снять выделение", "Deseleccionar todo", "إلغاء التحديد"),
        arrayOf("已选", "Selected", "Sélectionnés", "Выбрано", "Seleccionados", "المحدد"),
        arrayOf("加入歌单", "Add to Playlist", "Ajouter à une playlist", "Добавить в плейлист", "Añadir a lista", "إضافة إلى قائمة"),
        arrayOf("新建歌单并加入", "New Playlist", "Nouvelle playlist", "Новый плейлист", "Nueva lista", "قائمة جديدة"),
        arrayOf("加入播放列表", "Add to Queue", "Ajouter à la file", "Добавить в очередь", "Añadir a la cola", "إضافة إلى قائمة الانتظار"),
        arrayOf("添加至歌单", "Add to Playlist", "Ajouter à une playlist", "Добавить в плейлист", "Añadir a lista", "إضافة إلى قائمة"),
        arrayOf("新建歌单并添加", "Create Playlist", "Créer une playlist", "Создать плейлист", "Crear lista", "إنشاء قائمة"),
        arrayOf("批量操作", "Bulk Actions", "Actions groupées", "Групповые действия", "Acciones en lote", "إجراءات جماعية"),
        arrayOf("刷新", "Refresh", "Actualiser", "Обновить", "Actualizar", "تحديث"),
        arrayOf("重新扫描", "Rescan", "Réanalyser", "Пересканировать", "Volver a analizar", "إعادة المسح"),
        arrayOf("开启完整文件访问以扫描全部音频", "Enable full file access to scan all audio", "Autoriser l'accès complet aux fichiers pour analyser tous les audios", "Разрешить полный доступ к файлам для сканирования всей музыки", "Permitir acceso completo a archivos para analizar todo el audio", "تمكين الوصول الكامل إلى الملفات لمسح جميع الصوتيات"),
        arrayOf("开启", "Enable", "Activer", "Включить", "Activar", "تفعيل"),
        arrayOf("简介", "About", "À propos", "Описание", "Acerca de", "نبذة"),
        arrayOf("关于", "About", "À propos", "Об исполнителе", "Acerca de", "عن"),
        arrayOf("相似歌手", "Similar Artists", "Artistes similaires", "Похожие исполнители", "Artistas similares", "فنانون مشابهون"),
        arrayOf("热门歌曲", "Top Songs", "Titres populaires", "Популярные песни", "Canciones populares", "الأغاني الأكثر استماعًا"),
        arrayOf("精选专辑", "Essential Albums", "Albums essentiels", "Главные альбомы", "Álbumes esenciales", "ألبومات أساسية"),
        arrayOf("单曲与 EP", "Singles & EPs", "Singles et EP", "Синглы и EP", "Sencillos y EP", "الأغاني الفردية"),
        arrayOf("现场专辑", "Live Albums", "Albums live", "Концертные альбомы", "Álbumes en vivo", "ألبومات مباشرة"),
        arrayOf("合辑", "Compilations", "Compilations", "Сборники", "Recopilatorios", "مجموعات"),
        arrayOf("参与作品", "Appears On", "Apparaît dans", "Участие", "Aparece en", "يظهر في"),
        arrayOf("音乐视频", "Music Videos", "Clips vidéo", "Видеоклипы", "Vídeos musicales", "فيديوهات موسيقية"),
        arrayOf("歌手歌单", "Artist Playlists", "Playlists de l'artiste", "Плейлисты исполнителя", "Listas del artista", "قوائم الفنان"),
        arrayOf("取消关注", "Unfollow", "Ne plus suivre", "Отписаться", "Dejar de seguir", "إلغاء المتابعة"),
        arrayOf("关注歌手", "Follow Artist", "Suivre l'artiste", "Подписаться", "Seguir artista", "متابعة الفنان"),
        arrayOf("保存原图", "Save Full-Resolution Cover", "Enregistrer la pochette HD", "Сохранить обложку HD", "Guardar portada HD", "حفظ الغلاف بدقة كاملة"),
        arrayOf("已保存高清封面", "HD cover saved", "Pochette HD enregistrée", "HD-обложка сохранена", "Portada HD guardada", "تم حفظ الغلاف عالي الدقة"),
        arrayOf("暂无歌词", "No lyrics", "Aucune parole", "Нет текста", "Sin letra", "لا توجد كلمات"),
        arrayOf("正在加载", "Loading", "Chargement", "Загрузка", "Cargando", "جارٍ التحميل"),
        arrayOf("正在加载歌词…", "Loading lyrics…", "Chargement des paroles…", "Загрузка текста…", "Cargando letra…", "جارٍ تحميل الكلمات…"),
        arrayOf("正在搜索网易云曲库", "Searching NetEase Cloud", "Recherche sur NetEase", "Поиск в NetEase", "Buscando en NetEase", "جارٍ البحث في NetEase"),
        arrayOf("正在加载首页", "Loading home", "Chargement de l'accueil", "Загрузка главной", "Cargando inicio", "جارٍ تحميل الرئيسية"),
        arrayOf("刷新重试", "Retry", "Réessayer", "Повторить", "Reintentar", "إعادة المحاولة"),
        arrayOf("去设置", "Open Settings", "Ouvrir les réglages", "Открыть настройки", "Abrir ajustes", "فتح الإعدادات"),
        arrayOf("还没有消息，发一句打个招呼吧", "No messages yet. Say hello!", "Aucun message. Dites bonjour !", "Сообщений нет. Поздоровайтесь!", "¡Aún no hay mensajes. Saluda!", "لا توجد رسائل بعد، قل مرحبًا"),
        arrayOf("加载更早的消息", "Load older messages", "Charger les anciens messages", "Загрузить старые сообщения", "Cargar mensajes anteriores", "تحميل الرسائل الأقدم"),
        arrayOf("发起一起听", "Listen Together", "Écoute à deux", "Совместное прослушивание", "Escuchar juntos", "الاستماع معًا"),
        arrayOf("分享当前歌曲", "Share Current Song", "Partager le titre en cours", "Поделиться текущей песней", "Compartir canción actual", "مشاركة الأغنية الحالية"),
        arrayOf("搜索歌名或歌手", "Search songs or artists", "Rechercher un titre ou un artiste", "Поиск песен или исполнителей", "Buscar canciones o artistas", "ابحث عن أغنية أو فنان"),
        arrayOf("搜索专辑名或歌手", "Search albums or artists", "Rechercher un album ou un artiste", "Поиск альбомов или исполнителей", "Buscar álbumes o artistas", "ابحث عن ألبوم أو فنان"),
        arrayOf("综合", "Top Results", "Résultats", "Все результаты", "Resultados", "أفضل النتائج"),
        arrayOf("清除搜索历史", "Clear Search History", "Effacer l'historique", "Очистить историю поиска", "Borrar historial", "مسح سجل البحث"),
        arrayOf("最近搜索", "Recent Searches", "Recherches récentes", "Недавние запросы", "Búsquedas recientes", "عمليات البحث الأخيرة"),
        arrayOf("歌词", "Lyrics", "Paroles", "Текст песни", "Letra", "الكلمات"),
        arrayOf("选择歌手", "Choose Artist", "Choisir un artiste", "Выберите исполнителя", "Elegir artista", "اختر الفنان"),
        arrayOf("制作人员", "Credits", "Crédits", "Авторы", "Créditos", "فريق العمل"),
        arrayOf("复制全部", "Copy All", "Tout copier", "Копировать всё", "Copiar todo", "نسخ الكل"),
        arrayOf("复制", "Copy", "Copier", "Копировать", "Copiar", "نسخ"),
        arrayOf("保存", "Save", "Enregistrer", "Сохранить", "Guardar", "حفظ"),
        arrayOf("取消", "Cancel", "Annuler", "Отмена", "Cancelar", "إلغاء"),
        arrayOf("确定", "OK", "OK", "ОК", "Aceptar", "موافق"),
        arrayOf("删除", "Delete", "Supprimer", "Удалить", "Eliminar", "حذف"),
        arrayOf("重新下载", "Redownload", "Retélécharger", "Скачать заново", "Volver a descargar", "إعادة التنزيل"),
        arrayOf("加入队列", "Add to Queue", "Ajouter à la file", "В очередь", "Añadir a la cola", "إضافة للانتظار"),
        arrayOf("歌手详情", "Artist Details", "Fiche artiste", "Об исполнителе", "Detalles del artista", "تفاصيل الفنان"),
        arrayOf("专辑详情", "Album Details", "Fiche album", "Об альбоме", "Detalles del álbum", "تفاصيل الألبوم"),
        arrayOf("首歌曲", "songs", "titres", "песен", "canciones", "أغنية"),
        arrayOf("分钟", "min", "min", "мин", "min", "دقيقة"),
        arrayOf("离线模式", "Offline Mode", "Mode hors ligne", "Офлайн-режим", "Modo sin conexión", "وضع دون اتصال"),
        arrayOf("当前无网络，已进入离线模式", "No network — offline mode", "Hors ligne", "Нет сети — офлайн", "Sin red — modo sin conexión", "لا توجد شبكة، وضع دون اتصال"),
        arrayOf("网络已恢复，已退出离线模式", "Back online", "De nouveau en ligne", "Сеть восстановлена", "De nuevo en línea", "عاد الاتصال"),
        arrayOf("强制全部同步", "Force Full Sync", "Synchronisation complète", "Полная синхронизация", "Sincronización completa", "مزامنة كاملة"),
        arrayOf("检查更新", "Check for Updates", "Vérifier les mises à jour", "Проверить обновления", "Buscar actualizaciones", "التحقق من التحديثات"),
        arrayOf("字体", "Font", "Police", "Шрифт", "Fuente", "الخط"),
        arrayOf("歌词排版", "Lyrics Layout", "Mise en page des paroles", "Вид текста песни", "Diseño de la letra", "تخطيط الكلمات"),
        arrayOf("视频录制", "Video Recording", "Enregistrement vidéo", "Запись видео", "Grabación de vídeo", "تسجيل الفيديو"),
        arrayOf("3D 环绕", "3D Surround", "Son 3D", "Объёмный звук 3D", "Sonido 3D", "صوت محيطي ثلاثي الأبعاد"),
        arrayOf("导出歌单", "Export Playlists", "Exporter les playlists", "Экспорт плейлистов", "Exportar listas", "تصدير القوائم"),
        arrayOf("已清除搜索缓存", "Search cache cleared", "Cache de recherche vidé", "Кэш поиска очищен", "Caché de búsqueda borrada", "تم مسح ذاكرة البحث"),
        arrayOf("搜索缓存已清除，重新搜索即可看到新歌", "Search cache cleared — search again to see new songs", "Cache vidé — relancez la recherche", "Кэш очищен — повторите поиск", "Caché borrada — busca de nuevo", "تم مسح الذاكرة، ابحث مجددًا"),
        arrayOf("搜索缓存已清除", "Search cache cleared", "Cache de recherche vidé", "Кэш поиска очищен", "Caché de búsqueda borrada", "تم مسح ذاكرة البحث"),
        arrayOf("接入网易云可显示每日推荐等栏目", "Connect NetEase Cloud for recommendations", "Connectez NetEase pour les recommandations", "Подключите NetEase для рекомендаций", "Conecta NetEase para recomendaciones", "اربط NetEase لعرض التوصيات"),
        arrayOf("没有拿到专辑", "No albums found", "Aucun album", "Альбомы не найдены", "No se encontraron álbumes", "لم يتم العثور على ألبومات"),
        arrayOf("正在加载更多歌曲", "Loading more songs", "Chargement des titres", "Загрузка песен", "Cargando más canciones", "جارٍ تحميل المزيد"),
        arrayOf("正在加载更多专辑", "Loading more albums", "Chargement des albums", "Загрузка альбомов", "Cargando más álbumes", "جارٍ تحميل المزيد من الألبومات"),
        arrayOf("没有可用在线音频", "No online audio available", "Aucun audio en ligne", "Нет онлайн-аудио", "Sin audio en línea", "لا يوجد صوت متصل"),
        arrayOf("当前歌曲不是网易云歌曲，无法发送音乐私信", "This song is not from NetEase Cloud", "Ce titre ne vient pas de NetEase", "Песня не из NetEase", "Esta canción no es de NetEase", "هذه الأغنية ليست من NetEase"),
        arrayOf("这条消息没有可用的资源 id，无法打开", "Cannot open this message", "Impossible d'ouvrir ce message", "Не удалось открыть сообщение", "No se puede abrir el mensaje", "لا يمكن فتح هذه الرسالة"),
        arrayOf("暂不支持打开这类消息", "This message type is not supported", "Type de message non pris en charge", "Тип сообщения не поддерживается", "Tipo de mensaje no compatible", "نوع الرسالة غير مدعوم"),
        arrayOf("分享的资源", "Shared item", "Élément partagé", "Общий объект", "Elemento compartido", "عنصر مشارك"),
        arrayOf("歌曲：", "Song: ", "Titre : ", "Песня: ", "Canción: ", "أغنية: "),
        arrayOf("专辑：", "Album: ", "Album : ", "Альбом: ", "Álbum: ", "ألبوم: "),
        arrayOf("歌单：", "Playlist: ", "Playlist : ", "Плейлист: ", "Lista: ", "قائمة: "),
        arrayOf("歌手：", "Artist: ", "Artiste : ", "Исполнитель: ", "Artista: ", "فنان: "),
        arrayOf("首", " tracks", " titres", " треков", " pistas", " أغنية"),
        arrayOf("已关注", "Following", "Suivi", "Вы подписаны", "Siguiendo", "متابَع"),
        arrayOf("亮色", "Light", "Clair", "Светлая", "Claro", "فاتح"),
        arrayOf("暗色", "Dark", "Sombre", "Тёмная", "Oscuro", "داكن"),
        arrayOf("自动", "Auto", "Auto", "Авто", "Automático", "تلقائي"),
        arrayOf("录制列表", "Recordings", "Enregistrements", "Записи", "Grabaciones", "التسجيلات"),
        arrayOf("查看", "View", "Voir", "Открыть", "Ver", "عرض"),
        arrayOf("电池优化白名单", "Battery Optimization", "Optimisation batterie", "Оптимизация батареи", "Optimización de batería", "تحسين البطارية"),
        arrayOf("自启动 / 后台运行", "Auto-start / Background", "Démarrage auto / arrière-plan", "Автозапуск / фон", "Inicio automático / segundo plano", "التشغيل التلقائي / الخلفية"),
        arrayOf("刷新网络", "Refresh Network", "Actualiser le réseau", "Обновить сеть", "Actualizar red", "تحديث الشبكة"),
        arrayOf("接入网易云曲库", "Connect NetEase Cloud", "Connecter NetEase Cloud", "Подключить NetEase Cloud", "Conectar NetEase Cloud", "ربط مكتبة NetEase"),
        arrayOf("登录 / 注册", "Sign In / Sign Up", "Connexion / Inscription", "Вход / Регистрация", "Iniciar sesión / Registro", "تسجيل الدخول / إنشاء حساب"),
        arrayOf("退出", "Sign Out", "Déconnexion", "Выйти", "Cerrar sesión", "تسجيل الخروج"),
        arrayOf("跟随封面", "Follow Album Art", "Suivre la pochette", "По обложке", "Seguir portada", "حسب الغلاف"),
        arrayOf("应用", "Apply", "Appliquer", "Применить", "Aplicar", "تطبيق"),
        arrayOf("清空下载", "Clear Downloads", "Effacer les téléchargements", "Очистить загрузки", "Borrar descargas", "مسح التنزيلات"),
        arrayOf("更新说明", "Release Notes", "Notes de version", "Список изменений", "Notas de versión", "ملاحظات الإصدار"),
        arrayOf("更新", "Update", "Mettre à jour", "Обновить", "Actualizar", "تحديث"),
        arrayOf("字重", "Font Weight", "Graisse", "Насыщенность шрифта", "Grosor de fuente", "سماكة الخط"),
        arrayOf("字号", "Font Size", "Taille de police", "Размер шрифта", "Tamaño de fuente", "حجم الخط"),
        arrayOf("行距", "Line Spacing", "Interligne", "Межстрочный интервал", "Espaciado de líneas", "تباعد الأسطر"),
        arrayOf("自动", "Auto", "Auto", "Авто", "Automático", "تلقائي"),
        arrayOf("手动", "Manual", "Manuel", "Вручную", "Manual", "يدوي"),
        arrayOf("恢复默认", "Reset", "Réinitialiser", "Сбросить", "Restablecer", "استعادة الافتراضي"),
        arrayOf("范围", "Range", "Plage", "Диапазон", "Rango", "النطاق"),
        arrayOf("选择颜色", "Pick a color", "Choisir une couleur", "Выберите цвет", "Elegir color", "اختر لونًا"),
        arrayOf("界面语言，切换后所有文案实时更新；不翻译歌手、歌曲等资料信息", "UI language. All text updates instantly; artist and song metadata is not translated.", "Langue de l'interface, mise à jour instantanée ; les métadonnées ne sont pas traduites.", "Язык интерфейса применяется сразу; данные исполнителей и песен не переводятся.", "Idioma de la interfaz, cambio instantáneo; los metadatos no se traducen.", "لغة الواجهة تُطبّق فورًا؛ لا تُترجم بيانات الفنانين والأغاني"),
        arrayOf("当前：", "Current: ", "Actuel : ", "Текущий: ", "Actual: ", "الحالي: "),
        arrayOf("查看完整简介", "Full Description", "Description complète", "Полное описание", "Descripción completa", "الوصف الكامل"),
        arrayOf("暂无简介", "No description", "Aucune description", "Нет описания", "Sin descripción", "لا يوجد وصف"),
        arrayOf("来自本地资料库与已下载歌曲", "From your library and downloads", "Depuis votre bibliothèque et téléchargements", "Из медиатеки и загрузок", "De tu biblioteca y descargas", "من مكتبتك والتنزيلات"),

        arrayOf("未关注", "Not following", "Non suivi", "Нет подписки", "Sin seguir", "غير متابَع"),
    )

    /** 中文原文 -> 词条行 */
    private val INDEX: Map<String, Array<String>> by lazy {
        HashMap<String, Array<String>>(ROWS.size * 2).apply {
            ROWS.forEach { r -> this[r[0]] = r }
        }
    }

    /** 翻译缓存：切语言后不必每帧重复做简繁转换 */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun clearCache() { cache.clear() }

    /** 把中文界面文案转换成当前语言；未收录时保留原文 */
    fun t(zh: String): String {
        if (zh.isEmpty()) return zh
        val l = lang
        if (l == Lang.ZH_CN) return zh
        val key = l.tag + "|" + zh
        cache[key]?.let { return it }
        val row = INDEX[zh]
        val out = when {
            row != null -> when (l) {
                Lang.EN -> row[1]
                Lang.FR -> row[2]
                Lang.RU -> row[3]
                Lang.ES -> row[4]
                Lang.AR -> row[5]
                Lang.ZH_TW -> ZhConvert.toTrad(zh)
                else -> zh
            }
            // 未收录词条：繁体照样实时转换，其它语言保留中文（不空、不崩）
            l == Lang.ZH_TW -> runCatching { ZhConvert.toTrad(zh) }.getOrDefault(zh)
            else -> zh
        }
        if (cache.size > 4000) cache.clear()
        cache[key] = out
        return out
    }
}

/** 全局文案入口：任何界面字符串都经它，语言切换时实时重组 */
fun S(zh: String): String = L10n.t(zh)
