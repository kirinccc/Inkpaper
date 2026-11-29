package io.legado.app.inkpaper.tts

import java.security.MessageDigest

/**
 * Stable chapter identity helpers shared with the PC Breeze Studio pipeline.
 *
 * Every rule here mirrors `tools/breeze-studio/app/pipeline/splitter.py` so a chapter
 * recognised on Android maps to exactly the same offline pack on the PC side.
 */
object BreezeContentDigest {

    /**
     * PC replaces the web-novel indent marker `[袮꧁]` with a single space. The two
     * characters are also normalised individually so partially stripped text (for
     * example the output of `TextChapter.getNeedReadAloud`) is handled identically.
     */
    private val specialSpaceRegex = Regex("""\[袮꧁\]|[袮꧁]""")

    private val titleStripRegex = Regex(
        "[\\s\uFEFF，。！？：；、·—\\-_=~《》【】\\[\\]()（）\"'“”‘’「」『』.,!?;:/\\\\|]+"
    )

    /** 32-char lowercase MD5 of the raw book URL, identical to the PC `book_hash`. */
    fun bookHash(bookUrl: String): String {
        return md5Hex(bookUrl.toByteArray(Charsets.UTF_8))
    }

    /** Number of leading whitespace/ideographic-space characters in a raw paragraph. */
    fun leadingTrimLength(rawParagraph: String): Int {
        var count = 0
        while (count < rawParagraph.length) {
            val c = rawParagraph[count]
            if (c.code <= 0x20 || c == '\u3000') {
                count++
            } else {
                break
            }
        }
        return count
    }

    /** Normalise one paragraph: marker -> space, then trim ASCII control/space and U+3000. */
    fun normalizeParagraph(text: String): String {
        val replaced = specialSpaceRegex.replace(text, " ")
        return replaced.trim { it.code <= 0x20 || it == '\u3000' }
    }

    /** Normalise every paragraph and drop the ones that become empty. */
    fun normalizeParagraphs(paragraphs: List<String>): List<String> {
        return paragraphs.map { normalizeParagraph(it) }.filter { it.isNotEmpty() }
    }

    /** Comparison key used to detect a duplicated inline chapter title. */
    fun normalizeTitleForDedup(text: String): String {
        return titleStripRegex.replace(text.trim(), "").lowercase()
    }

    data class ChapterDigestResult(
        val contentDigest: String,
        val includesTitle: Boolean,
        val normalizedParagraphs: List<String>,
    )

    /**
     * Compute the 16-hex chapter digest, ignoring an inline chapter-title paragraph.
     * Mirrors `compute_content_digest` in the PC splitter.
     */
    fun computeContentDigest(
        paragraphs: List<String>,
        chapterTitle: String = "",
    ): ChapterDigestResult {
        val norm = normalizeParagraphs(paragraphs)
        val includesTitle = norm.isNotEmpty() &&
            chapterTitle.isNotBlank() &&
            normalizeTitleForDedup(norm[0]) == normalizeTitleForDedup(chapterTitle)
        val body = if (includesTitle) norm.drop(1) else norm
        val effective = body.ifEmpty { norm }
        val digest = sha256Hex(effective.joinToString("\n")).take(16)
        return ChapterDigestResult(
            contentDigest = digest,
            includesTitle = includesTitle,
            normalizedParagraphs = norm,
        )
    }

    /**
     * Locate the first pack segment that should play for the requested start position.
     *
     * @return the segment index, or `-1` when the pack does not cover the position.
     */
    fun resolveStartSegmentIndex(
        segments: List<ChapterPackSegment>,
        startParagraphIndex: Int,
        logicalTrimOffset: Int,
    ): Int {
        if (startParagraphIndex <= 0 && logicalTrimOffset <= 0) {
            // Start of chapter: include the optional paragraphIndex == -1 title announcement.
            return 0
        }
        for (index in segments.indices) {
            val seg = segments[index]
            if (seg.paragraphIndex < startParagraphIndex) continue
            if (seg.paragraphIndex == startParagraphIndex) {
                val segEnd = seg.charOffsetInParagraph + seg.charLength
                if (segEnd > logicalTrimOffset) return index
                continue
            }
            // First segment belonging to a later paragraph.
            return index
        }
        return -1
    }

    /**
     * Map every logical paragraph (the digest source, produced by
     * `TextChapter.getNeedReadAloud().split("\n")`) to its runtime paragraph index
     * (the playback source, `contentList`, which drops the chapter title and
     * punctuation-only dividers in paragraph mode).
     *
     * Unmatched logical paragraphs (title, dividers, punctuation-only lines) map to `-1`.
     * A forward-only cursor keeps the mapping monotonic, and the bounded window keeps a
     * duplicated paragraph from stealing the slot of a later one.
     */
    fun mapLogicalToRuntimeParagraphIndices(
        logicalParagraphs: List<String>,
        runtimeParagraphs: List<String>,
    ): IntArray {
        val normLogical = normalizeParagraphs(logicalParagraphs)
        val normRuntime = runtimeParagraphs.map { normalizeParagraph(it) }
        val result = IntArray(normLogical.size) { -1 }
        if (normLogical == normRuntime) {
            return IntArray(normLogical.size) { it }
        }
        var cursor = 0
        for (i in normLogical.indices) {
            val logical = normLogical[i]
            val limit = minOf(normRuntime.size, cursor + 8)
            var matched = -1
            for (k in cursor until limit) {
                val runtime = normRuntime[k]
                val sameOrPrefix = logical == runtime ||
                    (
                        logical.isNotEmpty() && runtime.isNotEmpty() &&
                            (logical.startsWith(runtime) || runtime.startsWith(logical))
                        )
                if (sameOrPrefix) {
                    matched = k
                    break
                }
            }
            if (matched >= 0) {
                result[i] = matched
                cursor = matched + 1
            }
        }
        return result
    }

    /**
     * Convert a runtime paragraph index back to the first logical paragraph that plays at
     * or after it.
     *
     * @return the logical index, `0` for the start of the chapter (so the title
     * announcement is kept), or `-1` when the runtime position is not covered.
     */
    fun findLogicalIndexForRuntimeParagraph(
        logicalToRuntime: IntArray,
        runtimeIndex: Int,
    ): Int {
        if (runtimeIndex <= 0) return 0
        for (i in logicalToRuntime.indices) {
            if (logicalToRuntime[i] >= runtimeIndex) return i
        }
        return -1
    }

    private fun md5Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("MD5").digest(bytes).toLowerHex()
    }

    private fun sha256Hex(text: String): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .toLowerHex()
    }

    private fun ByteArray.toLowerHex(): String {
        val hexChars = "0123456789abcdef"
        val builder = StringBuilder(size * 2)
        for (byte in this) {
            val value = byte.toInt() and 0xFF
            builder.append(hexChars[value ushr 4])
            builder.append(hexChars[value and 0x0F])
        }
        return builder.toString()
    }
}
