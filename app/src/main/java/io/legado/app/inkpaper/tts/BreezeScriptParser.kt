package io.legado.app.inkpaper.tts

data class DramaSpeechSegment(
    val paragraphIndex: Int,
    val quoteGlobalIndex: Int = -1,
    val charOffsetInParagraph: Int,
    val charLength: Int,
    val text: String,
    val isDialogue: Boolean,
    val speaker: String,
    val genderHint: String = "U",
    val ageHint: String = "adult",
    val emotionInstruction: String = "",
)

object BreezeScriptParser {
    const val MAX_BREEZE_TEXT_CHARS = 720
    const val DEFAULT_LOCAL_MAX_CHARS = 150

    private val silentRegex = Regex("""^[\s\p{C}\p{P}\p{Z}]+$""")
    private val openQuoteMap = mapOf(
        '“' to '”',
        '「' to '」',
        '『' to '』',
    )

    private val femaleCues = listOf(
        "她", "少女", "女子", "姑娘", "妇人", "美妇", "师姐", "师妹", "公主", "小姐",
        "大娘", "阿娘", "老娘", "娘亲", "娘子", "御姐", "姐姐", "大姐", "妈妈", "女帝", "仙子", "丫鬟",
    )
    private val maleCues = listOf(
        "他", "少年", "青年", "男子", "大汉", "壮汉", "老夫", "师兄", "师弟", "师哥",
        "公子", "少爷", "大哥", "哥哥", "老爹", "爹爹", "阿爸", "爸爸", "老者", "长老",
    )
    private val elderCues = listOf("老者", "老人", "老道", "老妪", "长老", "老夫", "老太", "太奶", "老爷子")
    private val objectPronounCuePattern = Regex(
        """(?:看|望|向|对|朝|给|把|被|同|和|跟|替|冲|问|答|牵|扶|拉|推|抱|盯|瞥|拍|拦|救|杀|追|叫|唤|劝|骂|打|瞪|扫)(?:了|过|着)?\s*(?:她|他)""",
    )
    private val objectPrepositionPrefixPattern = Regex(
        """(?:看|望|向|对|朝|给|把|被|同|和|跟|替|冲|问|答|牵|扶|拉|推|抱|盯|瞥|拍|拦|救|杀|追|叫|唤|劝|骂|打|瞪|扫)(?:了|过|着)?\s*$""",
    )

    private val speechVerbsPattern = Regex(
        """([\u4e00-\u9fa5]{1,8}?)(?:缓缓|轻轻|淡淡|冷冷|沉声|低声|大声|怒声|笑着|冷笑|嗤笑|咬牙|忍不住|突然|连忙|忙)?(?:说道|笑道|怒道|叹道|喝道|问道|答道|低声道|沉声道|冷笑道|嗤笑道|淡淡道|轻声道|朗声道|高声道|开口道|回道|回答|反问|追问|轻语|低语|喃喃道|冷哼道|沉吟道|喊道|叫道|叹了口气|冷笑一声|嗤笑一声|微微一笑|叹息道|叹息|道|说|问|喊|喝)"""
    )

    private data class EmotionCue(
        val keywords: List<String>,
        val instruction: String,
        val vocalTag: String = "",
    )

    private val emotionCues = listOf(
        EmotionCue(listOf("嗤笑", "冷笑", "嘲讽", "讥笑"), "语气带着一丝冷意与嘲讽，略显不屑。", "[笑]"),
        EmotionCue(listOf("轻笑", "浅笑", "失笑", "微笑", "笑道"), "语气温和带笑，轻松自然。", "[笑]"),
        EmotionCue(listOf("叹了口气", "长叹", "轻叹", "叹息", "叹道", "幽幽一叹"), "语气低缓，略带无奈与叹息。", "[叹气]"),
        EmotionCue(listOf("怒道", "怒吼", "暴喝", "喝道", "咆哮", "咬牙"), "情绪激动愤怒，语气强硬有力。"),
        EmotionCue(listOf("低声", "轻声", "耳语", "呢喃", "喃喃"), "压低声音轻声诉说，节奏缓慢。"),
        EmotionCue(listOf("颤声", "惊恐", "骇然", "咽了口唾沫"), "声音微微发颤，带着紧张与惊慌。"),
        EmotionCue(listOf("淡淡", "平静", "面无表情"), "语调平缓克制，冷静沉稳。"),
    )

    fun parseChapter(
        paragraphs: List<String>,
        mode: BreezeDramaMode,
        stylePreset: BreezeStylePreset,
        knownCharacters: Collection<String> = emptySet(),
        maxCharsPerSegment: Int = MAX_BREEZE_TEXT_CHARS,
    ): List<List<DramaSpeechSegment>> {
        var quoteIndex = 0
        return paragraphs.mapIndexed { pIndex, raw ->
            val segments = parseParagraph(
                paragraphIndex = pIndex,
                rawText = raw,
                mode = mode,
                stylePreset = stylePreset,
                knownCharacters = knownCharacters,
                startingQuoteIndex = quoteIndex,
                maxCharsPerSegment = maxCharsPerSegment,
            )
            quoteIndex += segments
                .filter { it.isDialogue && it.quoteGlobalIndex >= 0 }
                .distinctBy { it.quoteGlobalIndex }
                .size
            segments
        }
    }

    fun parseParagraph(
        paragraphIndex: Int,
        rawText: String,
        mode: BreezeDramaMode,
        stylePreset: BreezeStylePreset,
        knownCharacters: Collection<String> = emptySet(),
        startingQuoteIndex: Int = 0,
        maxCharsPerSegment: Int = MAX_BREEZE_TEXT_CHARS,
    ): List<DramaSpeechSegment> {
        if (rawText.isBlank() || silentRegex.matches(rawText)) return emptyList()

        if (mode == BreezeDramaMode.SINGLE_NARRATOR) {
            return splitOversizedSegment(
                paragraphIndex = paragraphIndex,
                quoteGlobalIndex = -1,
                charOffsetInParagraph = 0,
                rawSpan = rawText,
                isDialogue = false,
                speaker = BreezeCastStore.NARRATOR_SPEAKER,
                genderHint = "U",
                ageHint = "adult",
                emotionInstruction = stylePreset.instruction,
                maxCharsPerSegment = maxCharsPerSegment,
            )
        }

        val quoteSpans = findQuoteSpans(rawText)
        if (quoteSpans.isEmpty()) {
            return splitOversizedSegment(
                paragraphIndex = paragraphIndex,
                quoteGlobalIndex = -1,
                charOffsetInParagraph = 0,
                rawSpan = rawText,
                isDialogue = false,
                speaker = BreezeCastStore.NARRATOR_SPEAKER,
                genderHint = "U",
                ageHint = "adult",
                emotionInstruction = stylePreset.instruction,
                maxCharsPerSegment = maxCharsPerSegment,
            )
        }

        val result = ArrayList<DramaSpeechSegment>()
        var cursor = 0
        var nextQuoteIndex = startingQuoteIndex

        for (span in quoteSpans) {
            if (span.openIndex > cursor) {
                val narration = rawText.substring(cursor, span.openIndex)
                result += splitOversizedSegment(
                    paragraphIndex = paragraphIndex,
                    quoteGlobalIndex = -1,
                    charOffsetInParagraph = cursor,
                    rawSpan = narration,
                    isDialogue = false,
                    speaker = BreezeCastStore.NARRATOR_SPEAKER,
                    genderHint = "U",
                    ageHint = "adult",
                    emotionInstruction = stylePreset.instruction,
                    maxCharsPerSegment = maxCharsPerSegment,
                )
            }

            val innerStart = span.openIndex + 1
            val innerEnd = span.innerEnd
            if (innerEnd > innerStart) {
                val innerText = rawText.substring(innerStart, innerEnd)
                if (innerText.isNotBlank() && !silentRegex.matches(innerText)) {
                    val beforeContext = rawText.substring(
                        maxOf(cursor, span.openIndex - 45),
                        span.openIndex,
                    )
                    val afterContext = rawText.substring(
                        span.closeEndExclusive.coerceAtMost(rawText.length),
                        (span.closeEndExclusive + 25).coerceAtMost(rawText.length),
                    )
                    val contextWindow = "$beforeContext $afterContext"
                    val (speaker, gender, age) = inferSpeakerAndTraits(
                        beforeContext = beforeContext,
                        afterContext = afterContext,
                        knownCharacters = knownCharacters,
                    )
                    val cue = inferEmotionCue(contextWindow)
                    val vocalTag = cue?.vocalTag.orEmpty()
                    val chunks = splitOversizedSegment(
                        paragraphIndex = paragraphIndex,
                        quoteGlobalIndex = nextQuoteIndex,
                        charOffsetInParagraph = innerStart,
                        rawSpan = innerText,
                        isDialogue = true,
                        speaker = speaker,
                        genderHint = gender,
                        ageHint = age,
                        emotionInstruction = cue?.instruction.orEmpty(),
                        overrideCharLength = null,
                        maxCharsPerSegment = maxCharsPerSegment,
                    )
                    if (chunks.isNotEmpty()) {
                        result += if (chunks.size == 1) {
                            val only = chunks[0]
                            val spokenText = if (vocalTag.isNotEmpty() && !only.text.contains(vocalTag)) {
                                "$vocalTag ${only.text}"
                            } else {
                                only.text
                            }
                            listOf(
                                only.copy(
                                    charOffsetInParagraph = span.openIndex,
                                    charLength = span.closeEndExclusive - span.openIndex,
                                    text = spokenText,
                                ),
                            )
                        } else {
                            val lastIndex = chunks.lastIndex
                            chunks.mapIndexed { index, chunk ->
                                when (index) {
                                    0 -> {
                                        val spokenText = if (vocalTag.isNotEmpty() && !chunk.text.contains(vocalTag)) {
                                            "$vocalTag ${chunk.text}"
                                        } else {
                                            chunk.text
                                        }
                                        chunk.copy(
                                            charOffsetInParagraph = span.openIndex,
                                            charLength = (chunk.charOffsetInParagraph + chunk.charLength) - span.openIndex,
                                            text = spokenText,
                                        )
                                    }

                                    lastIndex -> chunk.copy(
                                        charLength = span.closeEndExclusive - chunk.charOffsetInParagraph,
                                    )

                                    else -> chunk
                                }
                            }
                        }
                        nextQuoteIndex++
                    }
                }
            }
            cursor = span.closeEndExclusive.coerceAtMost(rawText.length)
        }

        if (cursor < rawText.length) {
            val tail = rawText.substring(cursor)
            result += splitOversizedSegment(
                paragraphIndex = paragraphIndex,
                quoteGlobalIndex = -1,
                charOffsetInParagraph = cursor,
                rawSpan = tail,
                isDialogue = false,
                speaker = BreezeCastStore.NARRATOR_SPEAKER,
                genderHint = "U",
                ageHint = "adult",
                emotionInstruction = stylePreset.instruction,
                maxCharsPerSegment = maxCharsPerSegment,
            )
        }

        return result
    }

    private data class QuoteSpan(
        val openIndex: Int,
        val innerEnd: Int,
        val closeEndExclusive: Int,
    )

    private val unclosedQuotePrefixPattern = Regex(
        """(?:说道|问道|答道|回道|回答|笑道|怒道|叹道|喝道|喊道|叫道|低声道|沉声道|冷笑道|嗤笑道|淡淡道|开口道|问|说|答|道|喊|喝)$"""
    )

    private fun findQuoteSpans(text: String): List<QuoteSpan> {
        val spans = ArrayList<QuoteSpan>()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            val closing = openQuoteMap[ch]
            if (closing != null) {
                val closeIdx = text.indexOf(closing, i + 1)
                if (closeIdx > i + 1) {
                    spans.add(QuoteSpan(i, closeIdx, closeIdx + 1))
                    i = closeIdx + 1
                    continue
                }
                if (closeIdx < 0) {
                    val rest = text.substring(i + 1)
                    val prefix = text.substring(0, i).trimEnd()
                    val hasAnotherOpenQuote = openQuoteMap.keys.any { rest.contains(it) }
                    val prefixSuggestsDialogue = prefix.isNotEmpty() &&
                        (prefix.endsWith("：") || prefix.endsWith(":") ||
                            unclosedQuotePrefixPattern.containsMatchIn(prefix))
                    if (!hasAnotherOpenQuote &&
                        prefixSuggestsDialogue &&
                        rest.isNotBlank() &&
                        !silentRegex.matches(rest)
                    ) {
                        spans.add(QuoteSpan(i, text.length, text.length))
                        break
                    }
                }
            }
            i++
        }
        return spans
    }

    private fun inferSpeakerAndTraits(
        beforeContext: String,
        afterContext: String,
        knownCharacters: Collection<String>,
    ): Triple<String, String, String> {
        val searchOrder = listOf(beforeContext, afterContext)
        var detectedSpeaker = "人物对白"

        for (ctx in searchOrder) {
            if (ctx.isBlank()) continue
            var bestPos = -1
            var bestLen = -1
            var bestKnown: String? = null
            for (name in knownCharacters) {
                if (name.isBlank() || !ctx.contains(name)) continue
                var searchEnd = ctx.length
                while (searchEnd > 0) {
                    val pos = ctx.lastIndexOf(name, searchEnd - 1)
                    if (pos < 0) break
                    if (!objectPrepositionPrefixPattern.containsMatchIn(ctx.substring(0, pos))) {
                        if (pos > bestPos || (pos == bestPos && name.length > bestLen)) {
                            bestPos = pos
                            bestLen = name.length
                            bestKnown = name
                        }
                        break
                    }
                    searchEnd = pos
                }
            }
            if (bestKnown != null) {
                detectedSpeaker = bestKnown
                break
            }
            val verbMatch = speechVerbsPattern.findAll(ctx).lastOrNull()
            val candidate = verbMatch?.groupValues?.getOrNull(1)
            val sanitized = BreezeCastStore.sanitizeCharacterName(candidate, strictRule = true)
            if (sanitized != null) {
                detectedSpeaker = sanitized
                break
            }
        }

        // Before-quote cues bind to the closest preceding mention; an object pronoun
        // introduced by a verb/preposition belongs to the addressee, not the speaker.
        val beforeGender = inferGenderFromContext(
            context = beforeContext,
            nearestAtEnd = true,
            ignoreObjectPronouns = detectedSpeaker != "人物对白",
        )
        val gender = if (beforeGender != "U") {
            beforeGender
        } else {
            inferGenderFromContext(
                context = afterContext,
                nearestAtEnd = false,
                ignoreObjectPronouns = true,
            )
        }
        val age = if (elderCues.any { beforeContext.contains(it) }) {
            "elder"
        } else if (elderCues.any { afterContext.contains(it) }) {
            "elder"
        } else {
            "adult"
        }
        return Triple(detectedSpeaker, gender, age)
    }

    private fun inferGenderFromContext(
        context: String,
        nearestAtEnd: Boolean,
        ignoreObjectPronouns: Boolean,
    ): String {
        if (context.isBlank()) return "U"
        val text = if (ignoreObjectPronouns) {
            objectPronounCuePattern.replace(context, " ")
        } else {
            context
        }
        var bestIndex = if (nearestAtEnd) -1 else Int.MAX_VALUE
        var gender = "U"
        fun consider(cues: List<String>, cueGender: String) {
            for (cue in cues) {
                val index = if (nearestAtEnd) text.lastIndexOf(cue) else text.indexOf(cue)
                if (index < 0) continue
                val closer = if (nearestAtEnd) index > bestIndex else index < bestIndex
                if (gender == "U" || closer) {
                    bestIndex = index
                    gender = cueGender
                }
            }
        }
        consider(femaleCues, "F")
        consider(maleCues, "M")
        return gender
    }

    private fun inferEmotionCue(context: String): EmotionCue? {
        return emotionCues.firstOrNull { cue ->
            cue.keywords.any { context.contains(it) }
        }
    }

    internal fun splitOversizedSegment(
        paragraphIndex: Int,
        quoteGlobalIndex: Int,
        charOffsetInParagraph: Int,
        rawSpan: String,
        isDialogue: Boolean,
        speaker: String,
        genderHint: String,
        ageHint: String,
        emotionInstruction: String,
        overrideCharLength: Int? = null,
        maxCharsPerSegment: Int = MAX_BREEZE_TEXT_CHARS,
    ): List<DramaSpeechSegment> {
        if (rawSpan.isBlank() || silentRegex.matches(rawSpan)) return emptyList()
        val limit = maxCharsPerSegment.coerceAtLeast(20)
        if (rawSpan.length <= limit) {
            return listOf(
                DramaSpeechSegment(
                    paragraphIndex = paragraphIndex,
                    quoteGlobalIndex = quoteGlobalIndex,
                    charOffsetInParagraph = charOffsetInParagraph,
                    charLength = overrideCharLength ?: rawSpan.length,
                    text = rawSpan.trim(),
                    isDialogue = isDialogue,
                    speaker = speaker,
                    genderHint = genderHint,
                    ageHint = ageHint,
                    emotionInstruction = emotionInstruction,
                ),
            )
        }

        val chunks = ArrayList<DramaSpeechSegment>()
        var start = 0
        while (start < rawSpan.length) {
            var end = (start + limit).coerceAtMost(rawSpan.length)
            if (end < rawSpan.length) {
                if (Character.isHighSurrogate(rawSpan[end - 1])) end--
                val sentenceBreak = (end - 1 downTo start).firstOrNull {
                    rawSpan[it] in "。！？.!?；;\n"
                }
                val commaBreak = if (sentenceBreak == null) {
                    (end - 1 downTo start).firstOrNull { rawSpan[it] in "，,、" }
                } else null
                val chosen = sentenceBreak ?: commaBreak
                if (chosen != null && chosen > start) {
                    end = chosen + 1
                }
            }
            var trimmedStart = start
            var trimmedEnd = end
            while (trimmedStart < trimmedEnd && rawSpan[trimmedStart].isWhitespace()) trimmedStart++
            while (trimmedEnd > trimmedStart && rawSpan[trimmedEnd - 1].isWhitespace()) trimmedEnd--
            if (trimmedEnd > trimmedStart) {
                val chunkText = rawSpan.substring(trimmedStart, trimmedEnd)
                if (chunkText.isNotEmpty() && !silentRegex.matches(chunkText)) {
                    chunks.add(
                        DramaSpeechSegment(
                            paragraphIndex = paragraphIndex,
                            quoteGlobalIndex = quoteGlobalIndex,
                            charOffsetInParagraph = charOffsetInParagraph + trimmedStart,
                            charLength = trimmedEnd - trimmedStart,
                            text = chunkText,
                            isDialogue = isDialogue,
                            speaker = speaker,
                            genderHint = genderHint,
                            ageHint = ageHint,
                            emotionInstruction = emotionInstruction,
                        ),
                    )
                }
            }
            start = end
        }
        return chunks
    }
}
