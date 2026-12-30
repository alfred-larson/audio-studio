package studio.audio

internal data class YoutubeIssue(
    val message: String,
    val openVideo: Boolean = false,
    val renewTransfer: Boolean = false
)

private val forbidden = Regex("""(?i)\b(?:HTTP(?: Error)?[ :]+403|403[: ]+Forbidden|Response code: 403)\b""")
private val mediaFailure = Regex("""(?i)(?:download(?:ing)? (?:video data|fragment|audio data)|media response)""")

/** Classify the original message before shortening it. The CLI ends many distinct errors
 * with the same long help URL. Never put that footer, account data or signed URLs in the UI. */
internal fun youtubeIssue(message: String): YoutubeIssue? {
    val reason = message.substringBefore("https://github.com/yt-dlp/yt-dlp/wiki").lowercase()
    fun contains(vararg fragments: String) = fragments.any { it in reason }
    return when {
        contains("confirm your age", "age-restricted", "age restricted", "age verification",
            "age restriction", "verify your age", "подтвердите свой возраст") ->
            YoutubeIssue(localText("YouTube требует подтверждения возраста. Откройте запись в YouTube.", "YouTube requires age verification. Open this video in YouTube.", "YouTube вимагає підтвердження віку. Відкрийте відео в YouTube."), true)
        contains("content warning", "content check", "content_check_required", "inappropriate",
            "self-harm", "self harm", "suicide", "viewer discretion", "sensitive content",
            "предупреждение о контенте", "подтвердите, что хотите посмотреть") ->
            YoutubeIssue(localText("У записи есть предупреждение. Прочитайте его в YouTube.", "This video has a content warning. Read it in YouTube.", "Для цього відео є попередження. Прочитайте його в YouTube."), true)
        contains("private video", "members-only", "members only", "available to members",
            "not available in your country", "not made this video available", "not available in your region") ->
            YoutubeIssue(localText("YouTube ограничил доступ к записи. Подробности доступны в YouTube.", "YouTube restricted access. Open the video in YouTube for details.", "YouTube обмежив доступ до запису. Відкрийте відео в YouTube, щоб дізнатися більше."), true)
        contains("not a bot", "unusual traffic", "не робот") ->
            YoutubeIssue(localText("YouTube запросил проверку. Откройте запись в YouTube.", "YouTube requires verification. Open this video in YouTube.", "YouTube запитує підтвердження. Відкрийте відео в YouTube."), true)
        contains("sign in", "login required", "log in to", "login_required", "authentication required",
            "use --cookies", "войдите в аккаунт") ->
            YoutubeIssue(localText("Для этой записи YouTube требует входа или подтверждения.", "YouTube requires sign-in or confirmation for this video.", "Для цього відео YouTube вимагає входу або підтвердження."), true)
        contains("too many requests", "http error 429", "response code: 429") ->
            YoutubeIssue(localText("YouTube временно ограничил число запросов. Попробуйте позже.", "YouTube temporarily limited requests. Try again later.", "YouTube тимчасово обмежив кількість запитів. Спробуйте пізніше."))
        forbidden.containsMatchIn(reason) -> {
            val detail = youtubeRefusal(reason) ?: return null
            // Only a failed transfer of a previously issued media URL can be renewed.
            val failed = reason.lineSequence().last { forbidden.containsMatchIn(it) }
            YoutubeIssue(detail, true, mediaFailure.containsMatchIn(failed))
        }
        contains("format is not available", "no video formats", "no suitable formats") ->
            YoutubeIssue(localText("YouTube не предоставил доступный аудиопоток для этой записи.", "YouTube didn’t provide an available audio stream for this video.", "YouTube не надав доступного аудіопотоку для цього відео."), true)
        contains("video unavailable", "video is unavailable", "this video has been removed") ->
            YoutubeIssue(localText("Запись недоступна. Проверьте её в YouTube.", "Video unavailable. Check it in YouTube.", "Запис недоступний. Перевірте його в YouTube."), true)
        contains("cookies-to-yt-dlp", "--cookies", "cookies to yt-dlp") ||
            message.contains("pass-cookies-to-yt-dlp", ignoreCase = true) ->
            YoutubeIssue(localText("YouTube требует подтверждения доступа к записи.", "YouTube needs you to confirm access to this video.", "YouTube вимагає підтвердити доступ до відео."), true)
        contains("timed out", "timeout") ->
            YoutubeIssue(localText("YouTube не отвечает. Проверьте соединение и повторите попытку.", "YouTube isn’t responding. Check your connection and try again.", "YouTube не відповідає. Перевірте з’єднання й повторіть спробу."))
        else -> null
    }
}

internal fun youtubeErrorText(message: String, fallback: String): String {
    youtubeIssue(message)?.let { return it.message }
    val text = message.trim()
    if (text.isEmpty() || text.length > 200 || text.any { it == '\n' || it == '\r' } ||
        text.contains("://") || text.contains("cookies", true) || text.contains("authorization", true) ||
        text.contains("token=", true) || text.contains("ERROR:", true) || text.startsWith("[")) return fallback
    return text
}

// Only name the stage when the response actually identifies it. Different
// failures can share HTTP 403, including a refusal before any media request.
internal fun youtubeRefusal(message: String): String? {
    val denial = message.lineSequence().lastOrNull { forbidden.containsMatchIn(it) } ?: return null
    val detail = when {
        mediaFailure.containsMatchIn(denial) ->
            localText("сервер отказал в передаче файла", "the server declined the file transfer", "сервер відмовив у передаванні файлу")
        denial.contains("API page", true) || denial.contains("webpage", true) ||
            denial.contains("player response", true) ->
            localText("сервер отказал в получении данных о записи", "the server denied access to video details", "сервер відмовив у доступі до відомостей про відео")
        else -> localText("сервер отклонил запрос", "the server declined the request", "сервер відхилив запит")
    }
    return (when (StudioLanguage.current) { StudioLanguage.EN -> "YouTube · HTTP 403 · ${detail}. Try again later."; StudioLanguage.UK -> "YouTube · HTTP 403 · ${detail}. Спробуйте пізніше."; StudioLanguage.RU -> "YouTube · HTTP 403 · ${detail}. Повторите позже." })
}
