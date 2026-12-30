package studio.audio

/** Copy for a completely untouched file. A tag-only change keeps the encoded
 * audio packets. A cut, a sound edit or a requested conversion invokes DSP. */
internal enum class ExportMethod { ORIGINAL, TAGS, RENDER }

internal data class ExportPlan(
    val method: ExportMethod,
    val options: ExportOptions,
    val filename: String
) {
    val format get() = options.format
    val hasTags get() = format.canTag
}

private fun knownContainer(name: String): ExportFormat? {
    val extension = name.substringAfterLast('.', "").lowercase()
    return ExportFormat.entries.firstOrNull { it.canTag && it.extension == extension }
}

internal fun ExportOptions.fixedOutput(): ExportOptions = when {
    renderPolicy == RenderPolicy.FLOAT_RAW || format == ExportFormat.AUTO ->
        copy(format = ExportFormat.WAV, bits = 32, rate = SAMPLE_RATE)
    else -> this
}

// Many providers cap a filename at 255 bytes, not 255 characters.
// Leave room for an extension, the suffix and the system conflict number.
private fun String.shortName(): String {
    var length = 0
    var i = 0
    while (i < this.length) {
        val code = codePointAt(i)
        length += when {
            code < 128 -> 1
            code < 2048 -> 2
            code < 65536 -> 3
            else -> 4
        }
        if (length > 210 || code in 0xD800..0xDFFF) break
        i += Character.charCount(code)
    }
    return substring(0, i).trim(' ', '.').ifEmpty { "Audio" }
}

internal fun planExport(
    filename: String, preferred: ExportOptions,
    completeOriginal: Boolean, editTags: Boolean
): ExportPlan {
    val container = knownContainer(filename)
    val raw = preferred.renderPolicy == RenderPolicy.FLOAT_RAW
    val same = preferred.format == ExportFormat.AUTO && completeOriginal && !raw
    val extension = filename.substringAfterLast('.', "").takeIf { it.lowercase() in audioExtensions }
    val name = if (extension == null) filename else filename.dropLast(extension.length + 1)
    val base = name.mediaLabel(255).shortName()
    if (same && !editTags) {
        return ExportPlan(ExportMethod.ORIGINAL, preferred.copy(format = container ?: ExportFormat.AUTO),
            if (extension == null) base else "$base.$extension")
    }
    val method = if (same && container != null) ExportMethod.TAGS else ExportMethod.RENDER
    val options = if (method == ExportMethod.TAGS) preferred.copy(format = checkNotNull(container))
        else preferred.fixedOutput()
    return ExportPlan(method, options, "$base - edited.${options.format.extension}")
}

internal fun fallbackAudioMime(extension: String) = when (extension.lowercase()) {
    "wav" -> "audio/x-wav"
    "mp3", "mp2" -> "audio/mpeg"
    "flac" -> "audio/flac"
    "m4a", "alac" -> "audio/mp4"
    "aac" -> "audio/aac"
    "aiff", "aif" -> "audio/x-aiff"
    "ogg", "oga" -> "audio/ogg"
    "opus" -> "audio/opus"
    else -> "application/octet-stream"
}
