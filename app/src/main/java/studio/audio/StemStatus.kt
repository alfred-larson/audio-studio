package studio.audio

import studio.audio.stems.*
import java.io.File
import kotlin.math.roundToInt

// Budget twice the measured time for slower uploads, queues and four WAVs.
// The UI margin never feeds back into calibration or network timeouts.
internal const val SPLIT_MARGIN = 2

internal fun splitEstimate(frames: Long, factor: Double = .94): Int {
    if (frames <= 0) return 120 * SPLIT_MARGIN
    val slope = factor.takeIf { it.isFinite() && it in .15..6.0 } ?: .94
    val seconds = (8.0 + frames / 48000.0 * slope).roundToInt().coerceIn(10, Int.MAX_VALUE / SPLIT_MARGIN)
    return seconds * SPLIT_MARGIN
}

internal fun splitDuration(seconds: Int): String {
    val minutes = seconds / 60
    val s = seconds % 60
    val min = localText("мин", "min", "хв")
    val sec = localText("с", "s", "с")
    return when {
        minutes == 0 -> "$s $sec"
        s == 0 -> "$minutes $min"
        else -> "$minutes $min $s $sec"
    }
}

internal fun splitApprox(seconds: Int): String {
    val value = splitDuration(((seconds + 5) / 10).coerceAtLeast(1) * 10)
    return "≈ $value"
}

internal enum class SplitIssue(val label: StudioLabel) {
    OFFLINE(StudioLabel("Нет подключения к интернету.", "No internet connection.", "Немає підключення до інтернету.")),
    NETWORK(StudioLabel("Не удалось связаться с сервером.", "Can’t reach the server.", "Не вдалося зв’язатися із сервером.")),
    SERVICE(StudioLabel("Сервис временно недоступен.", "Service temporarily unavailable.", "Сервіс тимчасово недоступний.")),
    QUOTA(StudioLabel("Сервис ограничил запросы. Повторите позже.",
        "The service has limited requests. Try again later.", "Сервіс обмежив запити. Спробуйте пізніше.")),
    RESULT(StudioLabel("Не удалось проверить четыре дорожки. Исходник сохранён.",
        "Couldn’t verify all four tracks. Your original is safe.", "Не вдалося перевірити чотири доріжки. Оригінал збережено.")),
    SIZE(StudioLabel("Файл слишком большой для разделения.",
        "This recording is too large to separate.", "Файл завеликий для розділення.")),
    STORAGE(StudioLabel("Освободите место для четырёх дорожек.",
        "Free up space for the four tracks.", "Звільніть місце для чотирьох доріжок.")),
    LOCAL(StudioLabel("Не удалось подготовить звук на устройстве.",
        "Couldn’t prepare the audio on this device.", "Не вдалося підготувати звук на пристрої.")),
    EXPIRED(StudioLabel("Срок задания истёк. Потребуется новая отправка.",
        "The job expired. A new upload is required.", "Час завдання вичерпано. Потрібно надіслати аудіо знову.")),
    CANCELLED(StudioLabel("Разделение остановлено на устройстве.",
        "Separation stopped on this device.", "Розділення зупинено на пристрої.")),
    TIMEOUT(StudioLabel("Время ожидания истекло.", "The request timed out.", "Час очікування вичерпано."))
}

internal fun splitSize(bytes: Long): String {
    if (bytes < 1000) return "$bytes " + localText("Б", "B", "Б")
    val unit = if (bytes < 1_000_000) localText("КБ", "KB", "КБ") else localText("МБ", "MB", "МБ")
    val tenths = bytes / (if (bytes < 1_000_000) 100L else 100_000L)
    val decimal = if (tenths % 10 == 0L) "" else localText(",", ".", ",") + tenths % 10
    return "${tenths / 10}$decimal $unit"
}

private fun SplitProgress.amount(): String {
    val size = splitSize(bytes)
    if (total <= 0) return size
    val full = splitSize(total)
    return localText("$size из $full", "$size of $full", "$size із $full")
}

internal data class SplitFailure(val source: File, val issue: SplitIssue, val progress: SplitProgress) {
    val title get() = when (issue) {
        SplitIssue.CANCELLED -> localText("Остановлено", "Stopped", "Зупинено")
        SplitIssue.OFFLINE -> localText("Нет сети", "Offline", "Немає мережі")
        else -> localText("Ошибка", "Error", "Помилка")
    }

    val text: String get() {
        val reason = issue.label.text
        if (issue == SplitIssue.EXPIRED || issue == SplitIssue.CANCELLED) return reason
        val stage = when (progress.step) {
            SplitStep.CHECK, SplitStep.LOCAL, SplitStep.PREPARE ->
                localText("Трек не отправлен.", "Track not sent.", "Трек не надіслано.")
            SplitStep.UPLOAD -> when {
                progress.bytes == 0L -> localText("Отправка не началась.", "Upload didn’t start.", "Надсилання не почалося.")
                progress.confirming -> localText("Сервер не подтвердил приём файла.",
                    "The server didn’t confirm receipt.", "Сервер не підтвердив отримання файлу.")
                else -> {
                    val amount = progress.amount()
                    localText("Передано $amount.", "Sent $amount.", "Передано $amount.")
                }
            }
            SplitStep.SUBMIT -> localText("Сервер принял трек, но не подтвердил запуск.",
                "The server received the track but didn’t confirm the job.",
                "Сервер отримав трек, але не підтвердив запуск.")
            SplitStep.SEPARATE -> localText("Трек принят. Не удалось получить результат.",
                "Track received. Couldn’t retrieve the result.", "Трек отримано. Не вдалося отримати результат.")
            SplitStep.DOWNLOAD -> {
                val count = "${progress.count}/4"
                localText("Загружено дорожек $count.", "Downloaded $count tracks.", "Завантажено доріжок $count.")
            }
            else -> return reason
        }
        return "$reason $stage"
    }
}

internal data class SplitTask(
    val source: File,
    val started: Long,
    val estimate: Int,
    val progress: SplitProgress = SplitProgress(SplitStep.LOCAL),
    val cancelling: Boolean = false,
    val foreground: Boolean = true,
    val offline: Boolean = false,
    val signalAt: Int = 0
) {
    val label: String get() {
        if (cancelling) return localText("Остановка…", "Stopping…", "Зупинка…")
        if (offline && progress.network) return localText("Нет сети", "Offline", "Немає мережі")
        val count = "${progress.count}/4"
        val pct = progress.percent?.let { if (it == 0 && progress.bytes > 0) " <1%" else " $it%" }.orEmpty()
        return when (progress.step) {
            SplitStep.LOCAL -> localText("Проверка", "Checking", "Перевірка")
            SplitStep.CHECK -> localText("Подключение", "Connecting", "Підключення")
            SplitStep.PREPARE -> localText("Подготовка аудио", "Preparing audio", "Підготовка аудіо")
            SplitStep.UPLOAD -> if (progress.confirming) localText("Ждём ответ", "Awaiting reply", "Чекаємо на відповідь")
                else localText("Отправка$pct", "Uploading$pct", "Надсилання$pct")
            SplitStep.SUBMIT -> localText("Трек принят", "Track received", "Трек отримано")
            SplitStep.SEPARATE -> localText("Разделение", "Separating", "Розділення")
            SplitStep.DOWNLOAD -> localText("Загрузка$pct", "Downloading$pct", "Завантаження$pct")
            SplitStep.VERIFY -> localText("Проверка дорожек", "Verifying tracks", "Перевірка доріжок")
            SplitStep.DECODE -> localText("Подготовка · $count", "Decoding · $count", "Підготовка · $count")
            SplitStep.READY -> localText("Дорожки готовы", "Tracks ready", "Доріжки готові")
        }
    }

    val fraction: Float? get() = if (progress.step == SplitStep.DECODE) progress.count / 4f else progress.fraction

    fun detail(elapsed: Int): String {
        val idle = (elapsed - signalAt).coerceAtLeast(0)
        val rate = if (idle >= 3 || progress.perSecond <= 0 || offline) "" else
            " · " + splitSize(progress.perSecond) + localText("/с", "/s", "/с")
        return when (progress.step) {
            SplitStep.CHECK -> localText("Трек ещё не отправлен", "Track not sent yet", "Трек ще не надіслано")
            SplitStep.UPLOAD -> when {
                progress.confirming -> localText("Отправлено ${splitSize(progress.bytes)}",
                    "Sent ${splitSize(progress.bytes)}", "Надіслано ${splitSize(progress.bytes)}")
                progress.bytes == 0L -> localText("Отправка ещё не началась", "Upload hasn’t started yet", "Надсилання ще не почалося")
                else -> progress.amount() + rate
            }
            SplitStep.SUBMIT -> localText("Запускаем разделение…", "Starting separation…", "Запускаємо розділення…")
            SplitStep.SEPARATE -> if (progress.heartbeats == 0)
                localText("Сервер принял трек", "Track received", "Сервер отримав трек")
            else {
                val ago = splitDuration(idle)
                localText("Последний ответ сервера $ago назад", "Server replied $ago ago", "Остання відповідь сервера $ago тому")
            }
            SplitStep.DOWNLOAD -> {
                val count = "${progress.count}/4"
                val tracks = localText("Дорожки $count", "Tracks $count", "Доріжки $count")
                "$tracks · ${splitSize(progress.bytes)}$rate"
            }
            else -> label
        }
    }

    fun warning(elapsed: Int): String? {
        if (cancelling || !progress.network) return null
        if (offline) return localText("Нет подключения к интернету.", "No internet connection.", "Немає підключення до інтернету.")
        val idle = elapsed - signalAt
        val threshold = if (progress.step == SplitStep.SEPARATE) 30 else 5
        if (progress.retrying && idle < threshold) return if (progress.step == SplitStep.DOWNLOAD)
            localText("Повторяем загрузку дорожки…", "Retrying a track…", "Повторюємо завантаження доріжки…")
        else localText("Повторное подключение…", "Reconnecting…", "Повторне підключення…")
        if (idle < threshold) return null
        val time = splitDuration(idle)
        return when {
            progress.step == SplitStep.UPLOAD && !progress.confirming ->
                localText("Нет передачи $time", "No data sent for $time", "Немає передавання $time")
            progress.step == SplitStep.DOWNLOAD ->
                localText("Нет новых данных $time", "No data received for $time", "Немає нових даних $time")
            else -> localText("Сервер не отвечает $time", "No server reply for $time", "Сервер не відповідає $time")
        }
    }

    fun remaining(elapsed: Int): String? {
        if (estimate == 0 || progress.step == SplitStep.READY || warning(elapsed) != null) return null
        val left = estimate - elapsed
        return if (left >= 5) {
            val time = splitDuration((left + 2) / 5 * 5)
            localText("Осталось ≈ $time", "≈ $time left", "Залишилось ≈ $time")
        } else null
    }
}
