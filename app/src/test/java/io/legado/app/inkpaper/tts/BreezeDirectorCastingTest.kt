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
