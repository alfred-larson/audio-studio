package studio.audio

/** Typing only ranks the local library. A network query requires an explicit submit. */
internal data class SearchInput(val text: String = "", val submitted: String? = null) {
    val term get() = text.trim()
    val address get() = "://" in text || term.startsWith("www.", true)
    val canSubmit get() = term.isNotBlank() && !address && term.none(Char::isISOControl)

    fun edit(value: String): SearchInput {
        val next = value.take(180)
        return SearchInput(next, submitted?.takeIf { it == next.trim() })
    }

    fun submit() = copy(submitted = term.takeIf { canSubmit })
    fun reset() = copy(submitted = null)
}
