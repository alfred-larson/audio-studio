package studio.audio

private val deckLabels = linkedMapOf(
    "start" to StudioLabel("В начало трека", "Jump to start", "На початок треку"), "rewind" to StudioLabel("Назад на 5 секунд", "Back 5 seconds", "На 5 секунд назад"),
    "play" to StudioLabel("Воспроизведение", "Playback", "Відтворення"), "forward" to StudioLabel("Вперёд на 5 секунд", "Forward 5 seconds", "На 5 секунд уперед"),
    "repeat" to StudioLabel("Режим повтора", "Repeat mode", "Режим повтору"), "library" to StudioLabel("Плейлист", "Playlist", "Плейлист"), "previous" to StudioLabel("Предыдущий трек", "Previous track", "Попередній трек"),
    "next" to StudioLabel("Следующий трек", "Next track", "Наступний трек"), "open" to StudioLabel("Открыть файл", "Open file", "Відкрити файл"), "like" to StudioLabel("Любимые", "Favorites", "Улюблені"),
    "listen" to StudioLabel("Текст и прослушивание", "Lyrics and player", "Текст і плеєр"), "cues" to StudioLabel("Метки", "Markers", "Мітки"), "project" to StudioLabel("Сохранить проект", "Save project", "Зберегти проєкт"),
    "undo" to StudioLabel("Отменить правку", "Undo edit", "Скасувати зміну"), "redo" to StudioLabel("Повторить правку", "Redo edit", "Повторити зміну"),
    "bypass" to StudioLabel("Слушать оригинал", "Play original", "Слухати оригінал"), "takes" to StudioLabel("Сравнение A/B", "A/B comparison", "Порівняння A/B")
)

private fun buttons(vararg first: String): Map<String, StudioLabel> =
    (first.asList() + deckLabels.keys).associateWith(deckLabels::getValue)

internal enum class LayoutZone(
    private val caption: StudioLabel, val labels: Map<String, StudioLabel>, visibleCount: Int = labels.size
) {
    EDITOR(StudioLabel("Студия", "Studio", "Студія"), linkedMapOf(
        "player" to StudioLabel("Плеер", "Player", "Плеєр"),
        "crop" to StudioLabel("Обрезка аудио", "Trim audio", "Обрізка аудіо"), "presets" to StudioLabel("Пресеты", "Presets", "Пресети"),
        "main" to StudioLabel("Основные эффекты", "Main effects", "Основні ефекти"), "stems" to StudioLabel("Стемы", "Stems", "Стеми"),
        "reverb" to StudioLabel("Реверберация", "Reverb", "Реверберація"), "bass" to StudioLabel("Усиление баса", "Bass boost", "Підсилення басів"),
        "orbit" to StudioLabel("8D Audio"), "eq-header" to StudioLabel("Эквалайзер", "Equalizer", "Еквалайзер"), "echo" to StudioLabel("Задержка и эхо", "Delay and echo", "Затримка й відлуння"),
        "stereo" to StudioLabel("Стерео и баланс", "Stereo and balance", "Стерео й баланс"), "color" to StudioLabel("Реверс и окраска звука", "Reverse and tone", "Реверс і забарвлення звуку"),
        "filters" to StudioLabel("Частотные фильтры", "Frequency filters", "Частотні фільтри"), "dynamics" to StudioLabel("Компрессор и лимитер", "Compressor and limiter", "Компресор і лімітер"), "advanced-speed" to StudioLabel("Скорость · дополнительно", "Advanced speed controls", "Додаткові налаштування швидкості"),
        "export" to StudioLabel("Экспорт", "Export", "Експорт"), "diagnostics" to StudioLabel("Диагностика", "Diagnostics", "Діагностика")
    )),
    PLAYER(StudioLabel("Плеер", "Player", "Плеєр"), linkedMapOf(
        "track" to StudioLabel("Обложка и название", "Artwork and title", "Обкладинка й назва"), "wave" to StudioLabel("Волна", "Waveform", "Хвиля"), "clock" to StudioLabel("Время", "Time", "Час"),
        "transport" to StudioLabel("Кнопки плеера", "Player buttons", "Кнопки плеєра"), "meter" to StudioLabel("Уровень и RMS", "Level and RMS", "Рівень і RMS"), "tools" to StudioLabel("Правки и A/B", "Edits and A/B", "Зміни й A/B")
    ), 5),
    TRANSPORT(StudioLabel("Кнопки плеера", "Player buttons", "Кнопки плеєра"), deckLabels, 5),
    DOCK(StudioLabel("Нижняя панель", "Bottom bar", "Нижня панель"), buttons("library", "previous", "play", "next", "open"), 5),
    TOP(StudioLabel("Верхняя панель", "Top bar", "Верхня панель"), linkedMapOf(
        "theme" to StudioLabel("Смена темы", "Theme switch", "Перемикання теми"), "palette" to StudioLabel("Оформление", "Appearance", "Оформлення"), "search" to StudioLabel("Поиск музыки", "Search music", "Пошук музики")
    )),
    EFFECTS(StudioLabel("Основные эффекты", "Main effects", "Основні ефекти"), linkedMapOf(
        "speed" to StudioLabel("Скорость и тон", "Speed and pitch", "Швидкість і висота тону"), "reverb" to StudioLabel("Реверберация", "Reverb", "Реверберація"), "bass" to StudioLabel("Усиление баса", "Bass boost", "Підсилення басів"),
        "volume" to StudioLabel("Громкость", "Volume", "Гучність"), "level" to StudioLabel("Анализ громкости", "Loudness analysis", "Аналіз гучності"), "bypass" to StudioLabel("Слушать оригинал", "Play original", "Слухати оригінал")
    )),
    HOME(StudioLabel("Главная", "Home", "Головна"), linkedMapOf(
        "current" to StudioLabel("Текущий трек или открытие", "Current track or file picker", "Поточний трек або вибір файлу"), "groups" to StudioLabel("Плейлисты", "Playlists", "Плейлисти"),
        "picks" to StudioLabel("Недавно слушали", "Recently played", "Нещодавно слухали"), "projects" to StudioLabel("Проекты", "Projects", "Проєкти"),
        "collection" to StudioLabel("Альбомы и исполнители", "Albums and artists", "Альбоми й виконавці"), "emptyEditor" to StudioLabel("Вход в студию", "Studio shortcut", "Перехід до студії"),
        "sources" to StudioLabel("Источники и офлайн", "Sources and offline music", "Джерела й офлайн-музика"), "mix" to StudioLabel("Микс", "Mix", "Мікс")
    ), 7),
    ROOM(StudioLabel("Прослушивание", "Listening", "Прослуховування"), linkedMapOf(
        "monitor" to StudioLabel("Волна и спектр", "Waveform and spectrum", "Хвиля та спектр"), "pages" to StudioLabel("Обложка, текст и очередь", "Artwork, lyrics and queue", "Обкладинка, текст і черга"),
        "seek" to StudioLabel("Перемотка и время", "Seek bar and time", "Перемотування й час"), "transport" to StudioLabel("Кнопки управления", "Playback controls", "Елементи керування")
    )),
    PAGES(StudioLabel("Вкладки плеера", "Player tabs", "Вкладки плеєра"), linkedMapOf(
        "COVER" to StudioLabel("Обложка", "Artwork", "Обкладинка"), "WORDS" to StudioLabel("Текст", "Lyrics", "Текст"), "QUEUE" to StudioLabel("Очередь", "Queue", "Черга")
    )),
    ROOM_BUTTONS(StudioLabel("Кнопки прослушивания", "Listening controls", "Кнопки прослуховування"), buttons("library", "previous", "play", "next", "repeat")
        .filterKeys { it in setOf("library", "previous", "play", "next", "repeat", "like", "rewind", "forward", "start") }, 5);

    val title: String get() = caption.text

    val defaults = labels.keys.mapIndexed { index, id -> LayoutSlot(id, index < visibleCount) }
}

internal data class LayoutSlot(val id: String, val shown: Boolean)

/** Only stable keys and visibility are saved. Audio, effects and screen state live separately. */
@ConsistentCopyVisibility
internal data class StudioLayout private constructor(private val zones: Map<LayoutZone, List<LayoutSlot>>) {
    operator fun get(zone: LayoutZone): List<LayoutSlot> = zones.getValue(zone)

    fun visible(zone: LayoutZone): List<String> = get(zone).filter { it.shown }.map { it.id }

    private fun update(zone: LayoutZone, list: List<LayoutSlot>) = StudioLayout(zones + (zone to list))

    fun reset(zone: LayoutZone) = update(zone, zone.defaults)

    fun toggle(zone: LayoutZone, id: String): StudioLayout {
        val list = get(zone)
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return this
        return update(zone, list.toMutableList().apply { set(index, get(index).copy(shown = !get(index).shown)) })
    }

    fun move(zone: LayoutZone, id: String, to: Int): StudioLayout {
        val list = get(zone)
        val index = list.indexOfFirst { it.id == id }
        val destination = to.coerceIn(list.indices)
        if (index < 0 || index == destination) return this
        return update(zone, list.toMutableList().apply { add(destination, removeAt(index)) })
    }

    fun player(): List<String> = visible(LayoutZone.PLAYER).filter {
        it != "transport" || get(LayoutZone.TRANSPORT).any(LayoutSlot::shown)
    }

    fun listening() = visible(LayoutZone.ROOM).filter {
        when (it) {
            "pages" -> get(LayoutZone.PAGES).any(LayoutSlot::shown)
            "transport" -> get(LayoutZone.ROOM_BUTTONS).any(LayoutSlot::shown)
            else -> true
        }
    }

    fun effects(hasTrack: Boolean): List<String> =
        visible(LayoutZone.EFFECTS).filter { it != "level" || hasTrack }

    fun editor(hasTrack: Boolean): List<String> = visible(LayoutZone.EDITOR).filter {
        when (it) {
            "player" -> !hasTrack || player().isNotEmpty()
            "crop", "stems" -> hasTrack
            "main" -> effects(hasTrack).isNotEmpty()
            else -> true
        }
    }

    fun encode(): String = LayoutZone.entries.joinToString(";", prefix = "v=2;") { zone ->
        zone.name + "=" + get(zone).joinToString(",") { if (it.shown) it.id else "-" + it.id }
    }

    companion object {
        val default = StudioLayout(LayoutZone.entries.associateWith { it.defaults })

        fun decode(value: String?): StudioLayout {
            if (value.isNullOrBlank() || value.length > 16384) return default
            val rows = value.split(';').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            return StudioLayout(LayoutZone.entries.associateWith { zone ->
                val saved = rows[zone.name] ?: return@associateWith zone.defaults
                val seen = mutableSetOf<String>()
                val known = saved.split(',').mapNotNull { item ->
                    val id = item.removePrefix("-")
                    if (id in zone.labels && seen.add(id)) LayoutSlot(id, id == item) else null
                }
                // Restore newly introduced slots without moving any existing ones.
                val merged = known + zone.defaults.filter { it.id !in seen }
                if (zone != LayoutZone.EDITOR) return@associateWith merged
                // Migrate the original beta order once. A later manual move back to the player must stick.
                val oldOrder = "v" !in rows && merged.take(5).map { it.id } ==
                    listOf("player", "stems", "crop", "presets", "main")
                if ("stems" in seen && !oldOrder) merged else merged.toMutableList().apply {
                    val slot = removeAt(indexOfFirst { it.id == "stems" })
                    add(indexOfFirst { it.id == "main" } + 1, slot)
                }
            })
        }
    }
}

internal const val EQ_BAND_COUNT = 10
