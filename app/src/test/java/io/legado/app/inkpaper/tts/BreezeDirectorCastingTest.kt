package io.legado.app.inkpaper.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Phase 4B regression tests for AI director casting: voice gender inference, rule-based
 * speaker fallback, anti-flapping cast updates, roster annotations and salvage of a
 * truncated LLM JSON array.
 *
 * Pure JVM on purpose: [TemporaryFolder] only, no Robolectric and no `appCtx`.
 */
class BreezeDirectorCastingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val narratorId = "v_narrator"

    // ------------------------------------------------------------ BreezeApiClient

    @Test
    fun `classifyVoice recognizes english female male and neutral metadata`() {
        assertEquals("F", BreezeApiClient.classifyVoice("Alice", "warm female voice").first)
        assertEquals("M", BreezeApiClient.classifyVoice("gentleman", "").first)

        val (gender, ageGroup, _) = BreezeApiClient.classifyVoice(
            "系统·冷静机械",
            "中性理性声线，冷静平稳的系统助手",
        )
        assertEquals("U", gender)
        assertEquals("adult", ageGroup)
    }

    @Test
    fun `parseVoicesJson keeps explicit gender and age and falls back to classification`() {
        val json = """
            {
              "voices": [
                {
                  "voice_id": "v_explicit",
                  "name": "系统·冷静机械",
                  "description": "中性理性声线，冷静平稳的系统助手",
                  "gender": "U",
                  "age": "adult"
                },
                {
                  "voice_id": "v_fallback",
                  "name": "Alice",
                  "description": "warm female voice"
                }
              ]
            }
        """.trimIndent()

        val voices = BreezeApiClient.parseVoicesJson(json)

        assertEquals(2, voices.size)
        val explicit = voices.first { it.voiceId == "v_explicit" }
        assertEquals("an explicit `U` must win over the textual inference", "U", explicit.gender)
        assertEquals("adult", explicit.ageGroup)

        val fallback = voices.first { it.voiceId == "v_fallback" }
        assertEquals("F", fallback.gender)
        assertEquals("adult", fallback.ageGroup)
    }

    // ---------------------------------------------------------- BreezeScriptParser

    @Test
    fun `scriptParser uses the nearest preceding gender cue`() {
        val segment = dialogueSegment("她远远看着，他冷声说道：“滚。”")

        assertEquals("M", segment.genderHint)
        assertEquals("滚。", segment.text)
    }

    @Test
    fun `scriptParser ignores an object pronoun after the speaker was extracted`() {
        val segment = dialogueSegment(
            raw = "张三看了她一眼说道：“走吧。”",
            knownCharacters = setOf("张三"),
        )

        assertEquals("张三", segment.speaker)
        assertNotEquals("她 is the object of 看, not the speaker", "F", segment.genderHint)
        assertEquals("U", segment.genderHint)
    }

    @Test
    fun `scriptParser uses the nearest following gender cue`() {
        val segment = dialogueSegment("“快走！”他低声喝道，她点点头。")

        assertEquals("M", segment.genderHint)
        assertEquals("快走！", segment.text)
    }

    @Test
    fun `scriptParser treats an unclosed trailing quote with a speech cue as dialogue`() {
        val raw = "赤血童子问：“破晓道友，我有赤剑。"
        val segment = dialogueSegment(raw)

        assertTrue("a cue-introduced unclosed quote is dialogue", segment.isDialogue)
        assertEquals("赤血童子", segment.speaker)
        assertTrue("the offset must not be negative", segment.charOffsetInParagraph >= 0)
        assertTrue("the segment must not be empty", segment.charLength > 0)
        assertTrue(
            "the dialogue segment must stay inside the paragraph",
            segment.charOffsetInParagraph + segment.charLength <= raw.length,
        )
    }

    @Test
    fun `scriptParser extracts the speaker for answer and reply verbs`() {
        listOf("萧筱默回答：“走吧。”", "萧筱默回道：“走吧。”").forEach { raw ->
            val segment = dialogueSegment(raw)

            assertEquals(raw, "萧筱默", segment.speaker)
        }
    }

    // ------------------------------------------------------------- BreezeCastStore

    @Test
    fun `castStore keeps an existing same gender voice across batches`() {
        val castDir = tempFolder.newFolder("breeze_cast")
        val store = BreezeCastStore { castDir }
        store.saveVoiceCatalog(
            listOf(
                voice(narratorId, "旁白·低沉", "M"),
                voice("v_m1", "男声甲", "M"),
                voice("v_m2", "男声乙", "M"),
                voice("v_f1", "女声甲", "F"),
            ),
        )
        val bookUrl = "https://example.com/book/cast_keep"

        store.upsertAiCharacters(
            bookUrl = bookUrl,
            hints = listOf(
                AiCharacterHint(name = "林凡", gender = "M", preferredVoiceId = "v_m1"),
            ),
            narratorId = narratorId,
            defaultMaleId = "v_m1",
            defaultFemaleId = "v_f1",
            defaultElderId = "",
        )
        assertEquals(
            "v_m1",
            store.getBookCast(bookUrl).first { it.name == "林凡" }.voiceId,
        )

        // A later batch proposes another male voice; the already assigned one must not flap.
        store.upsertAiCharacters(
            bookUrl = bookUrl,
            hints = listOf(
                AiCharacterHint(name = "林凡", gender = "M", preferredVoiceId = "v_m2"),
            ),
            narratorId = narratorId,
            defaultMaleId = "v_m1",
            defaultFemaleId = "v_f1",
            defaultElderId = "",
        )

        val entry = store.getBookCast(bookUrl).first { it.name == "林凡" }
        assertEquals("v_m1", entry.voiceId)
        assertEquals("男声甲", entry.voiceName)
        assertEquals("M", entry.gender)
    }

    @Test
    fun `castStore corrects a low confidence gender and reselects a matching voice`() {
        val castDir = tempFolder.newFolder("breeze_cast")
        val store = BreezeCastStore { castDir }
        store.saveVoiceCatalog(
            listOf(
                voice(narratorId, "旁白·低沉", "M"),
                voice("v_f1", "女声·轻柔", "F"),
                voice("v_m1", "男声·沉稳", "M"),
            ),
        )
        val bookUrl = "https://example.com/book/cast_fix"

        store.upsertAiCharacters(
            bookUrl = bookUrl,
            hints = listOf(
                AiCharacterHint(name = "苏晴", gender = "F", preferredVoiceId = "v_f1"),
            ),
            narratorId = narratorId,
            defaultMaleId = "v_m1",
            defaultFemaleId = "v_f1",
            defaultElderId = "",
        )
        val misjudged = store.getBookCast(bookUrl).first { it.name == "苏晴" }
        assertEquals("F", misjudged.gender)
        assertEquals("v_f1", misjudged.voiceId)
        assertTrue("the correction only applies to low confidence lines", misjudged.lineCount <= 2)

        store.upsertAiCharacters(
            bookUrl = bookUrl,
            hints = listOf(
                AiCharacterHint(name = "苏晴", gender = "M", preferredVoiceId = "v_m1"),
            ),
            narratorId = narratorId,
            defaultMaleId = "v_m1",
            defaultFemaleId = "v_f1",
            defaultElderId = "",
        )

        val corrected = store.getBookCast(bookUrl).first { it.name == "苏晴" }
        assertEquals("M", corrected.gender)
        assertEquals("v_m1", corrected.voiceId)
        assertEquals("男声·沉稳", corrected.voiceName)
    }

    @Test
    fun `buildCastingRosterForPrompt excludes narrator balances genders and marks used voices`() {
        val castDir = tempFolder.newFolder("breeze_cast")
        val store = BreezeCastStore { castDir }
        store.saveVoiceCatalog(
            listOf(
                voice(narratorId, "旁白·低沉", "M", "沉稳旁白"),
                voice("v_m1", "青年男声·林", "M", "沉稳青年男"),
                voice("v_m2", "大叔男声", "M", "低沉大叔"),
                voice("v_f1", "清冷女声·苏", "F", "清冷御姐"),
                voice("v_f2", "温柔女声", "F", "温柔少女"),
                voice("v_u1", "系统中性声", "U", "冷静机械系统"),
            ),
        )
        val bookUrl = "https://example.com/book/roster"
        store.upsertAiCharacters(
            bookUrl = bookUrl,
            hints = listOf(
                AiCharacterHint(
                    name = "林凡",
                    gender = "M",
                    ageGroup = "adult",
                    persona = "沉稳青年",
                    preferredVoiceId = "v_m1",
                ),
                AiCharacterHint(
                    name = "苏晴",
                    gender = "F",
                    ageGroup = "adult",
                    persona = "清冷御姐",
                    preferredVoiceId = "v_f1",
                ),
            ),
            narratorId = narratorId,
            defaultMaleId = "v_m1",
            defaultFemaleId = "v_f1",
            defaultElderId = "",
        )

        val roster = store.buildCastingRosterForPrompt(narratorId = narratorId, bookUrl = bookUrl)

        assertTrue(roster.isNotBlank())
        assertFalse("the narrator must not be cast as a character", roster.contains(narratorId))
        assertTrue(roster.lines().all { it.startsWith("- ") })

        val maleUsedLine = roster.lines().first { it.contains("v_m1") }
        assertTrue("male voice must be labelled 男", maleUsedLine.contains("| 男 |"))
        assertTrue(
            "a used voice is annotated at the end of its line",
            maleUsedLine.endsWith("[已用: 林凡]"),
        )

        val femaleUsedLine = roster.lines().first { it.contains("v_f1") }
        assertTrue("female voice must be labelled 女", femaleUsedLine.contains("| 女 |"))
        assertTrue(femaleUsedLine.endsWith("[已用: 苏晴]"))

        assertEquals("2 male voices in the roster", 2, roster.lines().count { it.contains("| 男 |") })
        assertEquals("2 female voices in the roster", 2, roster.lines().count { it.contains("| 女 |") })
        assertEquals(
            "male and female pools are balanced",
            roster.lines().count { it.contains("| 男 |") },
            roster.lines().count { it.contains("| 女 |") },
        )
    }

    // -------------------------------------------------------------- BreezeAiDirector

    @Test
    fun `parseAttributionsJson salvages complete objects from a truncated array`() {
        // Truncated after 未完: the last object has no closing brace and the array has no `]`.
        // Braces and escaped quotes inside strings must not confuse the salvage scanner.
        val truncated = """
            [
              {"q":0,"speaker":"林{凡","gender":"M","age":"adult","persona":"清冷\"御姐\"{测试}","voice_id":"v_m1","emotion":"说\"走\"吧","vocal":""},
              {"q":1,"speaker":"苏\"晴","gender":"F","age":"adult","persona":"温柔{少女}","voice_id":"v_f1","emotion":"轻笑","vocal":"笑"},
              {"q":2,"speaker":"张三","gender":"M","age":"adult","persona":"未完
        """.trimIndent()

        val attributions = BreezeAiDirector.parseAttributionsJson(truncated)

        assertEquals(2, attributions.size)

        val first = attributions[0]
        assertEquals(0, first.q)
        assertEquals("林{凡", first.speaker)
        assertEquals("M", first.gender)
        assertEquals("清冷\"御姐\"{测试}", first.persona)
        assertEquals("说\"走\"吧", first.emotion)

        val second = attributions[1]
        assertEquals(1, second.q)
        assertEquals("苏\"晴", second.speaker)
        assertEquals("F", second.gender)
        assertEquals("温柔{少女}", second.persona)
        assertEquals("笑", second.vocal)
    }

    // --------------------------------------------------------- T17: Android P0 sync

    @Test
    fun `castStore enforces same chapter mutex isolation and schema roundtrip`() {
        val castDir = tempFolder.newFolder("breeze_cast_t17")
        val store = BreezeCastStore { castDir }
        store.saveVoiceCatalog(
            listOf(
                voice("narr_male_steady", "旁白·沉稳", "M", "说书人"),
                voice("voc_narrator_male", "旧旁白男", "M", "旧旁白"),
                voice("voc_youth_male", "旧青年男", "M", "旧版男声"),
                voice("char_m_youth_bright", "少年·明朗", "M", "青年男声"),
                voice("char_m_adult_cold", "冷峻·成年", "M", "成年冷峻男声"),
                voice("char_u_system_ai", "系统·机械", "U", "冷静机械电子系统"),
            ),
        )
        val bookUrl = "https://example.com/book/t17_mutex"

        // Same-chapter two new male characters with identical preferredVoiceId must diverge,
        // and non-system U character "鬼脸" must never receive char_u_system_ai,
        // while legacy voc_* and narrator voices must not be chosen when char_* exist.
        store.upsertAiCharacters(
            bookUrl = bookUrl,
            hints = listOf(
                AiCharacterHint(name = "甲", gender = "M", preferredVoiceId = "char_m_youth_bright"),
                AiCharacterHint(name = "乙", gender = "M", preferredVoiceId = "char_m_youth_bright"),
                AiCharacterHint(name = "鬼脸", gender = "U", preferredVoiceId = "char_u_system_ai"),
                AiCharacterHint(name = "系统", gender = "U", preferredVoiceId = "char_u_system_ai"),
            ),
            narratorId = "narr_male_steady",
            defaultMaleId = "char_m_youth_bright",
            defaultFemaleId = "",
            defaultElderId = "",
        )

        val entries = store.getBookCast(bookUrl).associateBy { it.name }
        assertEquals("char_m_youth_bright", entries.getValue("甲").voiceId)
        assertEquals("char_m_adult_cold", entries.getValue("乙").voiceId)
        assertNotEquals("char_u_system_ai", entries.getValue("鬼脸").voiceId)
        assertEquals("char_u_system_ai", entries.getValue("系统").voiceId)
        assertFalse(entries.values.any { it.voiceId == "voc_narrator_male" || it.voiceId == "voc_youth_male" })

        val roster = store.buildCastingRosterForPrompt(narratorId = "narr_male_steady", bookUrl = bookUrl)
        assertFalse(roster.contains("voc_narrator_male"))
        assertFalse(roster.contains("voc_youth_male"))

        // Roundtrip new schema fields through mergeRemoteCast & exportBookCastJson.
        val merged = store.mergeRemoteCast(
            bookUrl = bookUrl,
            remoteEntries = listOf(
                CharacterCastEntry(
                    name = "甲",
                    gender = "M",
                    voiceId = "char_m_youth_bright",
                    genderConfidence = "high",
                    genderVotes = mapOf("M" to 5, "F" to 0),
                    personaTags = listOf("明朗", "少年"),
                    castStabilized = true,
                ),
            ),
        ).associateBy { it.name }
        val roundtripped = merged.getValue("甲")
        assertEquals("high", roundtripped.genderConfidence)
        assertEquals(mapOf("M" to 5, "F" to 0), roundtripped.genderVotes)
        assertEquals(listOf("明朗", "少年"), roundtripped.personaTags)
        assertTrue(roundtripped.castStabilized)
        val exported = store.exportBookCastJson(bookUrl)
        assertTrue(exported.contains("genderConfidence"))
        assertTrue(exported.contains("castStabilized"))

        // Hardened parser skips object-positioned names and strict rule names.
        val objSeg = dialogueSegment(
            raw = "他牵着苏晴的手说道：“跟我走。”",
            knownCharacters = setOf("苏晴"),
        )
        assertNotEquals("苏晴", objSeg.speaker)
        assertEquals(null, BreezeCastStore.sanitizeCharacterName("萧筱默诧异", strictRule = true))
    }

    // ------------------------------------------------- T14-T16: Batch 4C sync

    @Test
    fun `castStore matches the twelve persona groups including rough sly charm capable`() {
        val castDir = tempFolder.newFolder("breeze_cast_personas")
        val store = BreezeCastStore { castDir }
        store.saveVoiceCatalog(
            listOf(
                voice("v_narrator", "旁白·低沉", "M", "沉稳旁白"),
                voice("v_m_plain", "普通男声", "M", "普通的成年男声"),
                voice("v_m_rough", "粗犷·豪迈大汉", "M", "沙哑粗犷的成年男声"),
                voice("v_m_sly", "阴柔·谋士", "M", "阴沉诡谲的成年男声"),
                voice("v_m_scholar", "儒雅·书生", "M", "温润清润的成年男声"),
                voice("v_m_arrogant", "桀骜·轻狂", "M", "傲慢张扬的成年男声"),
                voice("v_f_plain", "普通女声", "F", "普通的成年女声"),
                voice("v_f_charm", "妩媚·妖娆", "F", "慵懒妩媚的成年女声"),
                voice("v_f_capable", "干练·女强", "F", "利落果断的成年女声"),
            ),
        )
        val bookUrl = "https://example.com/book/persona_traits"

        store.upsertAiCharacters(
            bookUrl = bookUrl,
            hints = listOf(
                AiCharacterHint(name = "秦猛", gender = "M", persona = "粗犷豪迈"),
                AiCharacterHint(name = "沈谋", gender = "M", persona = "阴柔诡谲"),
                AiCharacterHint(name = "苏媚", gender = "F", persona = "妩媚妖娆"),
                AiCharacterHint(name = "顾飒", gender = "F", persona = "干练女强"),
                AiCharacterHint(name = "文清", gender = "M", persona = "儒雅书生"),
                AiCharacterHint(name = "张扬", gender = "M", persona = "桀骜轻狂"),
            ),
            narratorId = "v_narrator",
            defaultMaleId = "v_m_plain",
            defaultFemaleId = "v_f_plain",
            defaultElderId = "",
        )

        val entries = store.getBookCast(bookUrl).associateBy { it.name }
        assertEquals("v_m_rough", entries.getValue("秦猛").voiceId)
        assertEquals("v_m_sly", entries.getValue("沈谋").voiceId)
        assertEquals("v_f_charm", entries.getValue("苏媚").voiceId)
        assertEquals("v_f_capable", entries.getValue("顾飒").voiceId)
        assertEquals("v_m_scholar", entries.getValue("文清").voiceId)
        assertEquals("v_m_arrogant", entries.getValue("张扬").voiceId)

        // personaTags enrich the persona text when the voice profile has no tags.
        val taggedBook = "https://example.com/book/persona_tags_fallback"
        store.mergeRemoteCast(
            bookUrl = taggedBook,
            remoteEntries = listOf(
                CharacterCastEntry(
                    name = "石猛",
                    gender = "M",
                    voiceId = "",
                    personaTags = listOf("粗犷"),
                ),
            ),
        )
        store.upsertAiCharacters(
            bookUrl = taggedBook,
            hints = listOf(AiCharacterHint(name = "石猛", gender = "M")),
            narratorId = "v_narrator",
            defaultMaleId = "v_m_plain",
            defaultFemaleId = "v_f_plain",
            defaultElderId = "",
        )
        assertEquals(
            "v_m_rough",
            store.getBookCast(taggedBook).first { it.name == "石猛" }.voiceId,
        )
    }

    @Test
    fun `castStore flips gender by cumulative votes beyond two lines and respects locks`() {
        val castDir = tempFolder.newFolder("breeze_cast_votes")
        val store = BreezeCastStore { castDir }
        store.saveVoiceCatalog(
            listOf(
                voice("v_narrator", "旁白·低沉", "M", "沉稳旁白"),
                voice("v_m1", "男声·沉稳", "M", "沉稳的成年男声"),
                voice("v_f1", "女声·清柔", "F", "清柔的成年女声"),
            ),
        )
        val bookUrl = "https://example.com/book/gender_votes"
        store.mergeRemoteCast(
            bookUrl = bookUrl,
            remoteEntries = listOf(
                CharacterCastEntry(
                    name = "秦墨",
                    gender = "M",
                    voiceId = "v_m1",
                    voiceName = "男声·沉稳",
                    lineCount = 5,
                    genderVotes = mapOf("M" to 0, "F" to 0),
                ),
                CharacterCastEntry(
                    name = "裴照",
                    gender = "M",
                    voiceId = "v_m1",
                    voiceName = "男声·沉稳",
                    lineCount = 5,
                    genderVotes = mapOf("M" to 3, "F" to 0),
                ),
                CharacterCastEntry(
                    name = "萧决",
                    gender = "M",
                    voiceId = "v_m1",
                    voiceName = "男声·沉稳",
                    lockedByUser = true,
                    lineCount = 5,
                    genderVotes = mapOf("M" to 0, "F" to 0),
                ),
            ),
        )

        store.upsertAiCharacters(
            bookUrl = bookUrl,
            hints = listOf(
                AiCharacterHint(name = "秦墨", gender = "F", preferredVoiceId = "v_f1"),
            ),
            narratorId = "v_narrator",
            defaultMaleId = "v_m1",
            defaultFemaleId = "v_f1",
            defaultElderId = "",
        )
        val flipped = store.getBookCast(bookUrl).first { it.name == "秦墨" }
        assertEquals("F", flipped.gender)
        assertEquals("v_f1", flipped.voiceId)
        assertEquals("女声·清柔", flipped.voiceName)
        assertEquals(5, flipped.lineCount)
        assertTrue(flipped.genderVotes.getValue("F") >= flipped.genderVotes.getValue("M") + 2)
        assertFalse(flipped.castStabilized)

        // One opposing hint is not enough while the cumulative margin is < 2.
        store.upsertAiCharacters(
            bookUrl = bookUrl,
            hints = listOf(
                AiCharacterHint(name = "裴照", gender = "F", preferredVoiceId = "v_f1"),
            ),
            narratorId = "v_narrator",
            defaultMaleId = "v_m1",
            defaultFemaleId = "v_f1",
            defaultElderId = "",
        )
        val guarded = store.getBookCast(bookUrl).first { it.name == "裴照" }
        assertEquals("M", guarded.gender)
        assertEquals("v_m1", guarded.voiceId)
        assertEquals(2, guarded.genderVotes.getValue("F"))

        // A user lock is never broken by the accumulated votes.
        store.upsertAiCharacters(
            bookUrl = bookUrl,
            hints = listOf(
                AiCharacterHint(name = "萧决", gender = "F", preferredVoiceId = "v_f1"),
            ),
            narratorId = "v_narrator",
            defaultMaleId = "v_m1",
            defaultFemaleId = "v_f1",
            defaultElderId = "",
        )
        val locked = store.getBookCast(bookUrl).first { it.name == "萧决" }
        assertEquals("M", locked.gender)
        assertEquals("v_m1", locked.voiceId)
        assertTrue(locked.lockedByUser)
    }

    // ------------------------------------------------------------------- helpers

    private fun voice(
        voiceId: String,
        name: String,
        gender: String,
        description: String = "",
    ) = BreezeVoiceProfile(
        voiceId = voiceId,
        name = name,
        description = description,
        gender = gender,
    )

    private fun dialogueSegment(
        raw: String,
        knownCharacters: Collection<String> = emptySet(),
    ): DramaSpeechSegment {
        val segments = BreezeScriptParser.parseParagraph(
            paragraphIndex = 0,
            rawText = raw,
            mode = BreezeDramaMode.LOCAL_MULTI_VOICE,
            stylePreset = BreezeStylePreset.DEFAULT,
            knownCharacters = knownCharacters,
        )
        return segments.first { it.isDialogue }
    }
}
