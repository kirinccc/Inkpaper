package io.legado.app.inkpaper.tts

import io.legado.app.model.resolveReadAloudEngineName
import io.legado.app.service.classifyRemoteChapterStatus
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 5 regression tests for the pure-JVM offline audiobook sync protocol.
 *
 * Covers the Studio submit/health JSON contract, the remote chapter state classifier,
 * the read-aloud engine name contract and the LAN URL/token helpers. No Android
 * runtime is required: every entry point exercised here is pure JVM code.
 */
class BreezeOfflineSyncTest {

    private val bookUrl = "https://example.com/book/1001"
    private val bookHash = "0123456789abcdef0123456789abcdef"
    private val bookTitle = "离线测试书"

    // ------------------------------------------------------------------ buildSubmitJobJson

    @Test
    fun `buildSubmitJobJson serializes top level fields and optional job id`() {
        val withJobId = buildSubmitJobJson(
            bookUrl = bookUrl,
            bookHash = bookHash,
            bookTitle = bookTitle,
            chapters = listOf(chapterPayload(0)),
            jobId = "job-0001",
        )

        assertEquals(bookUrl, withJobId.get("bookUrl").asString)
        assertEquals(bookHash, withJobId.get("bookHash").asString)
        assertEquals(bookTitle, withJobId.get("bookTitle").asString)
        assertTrue(withJobId.get("chapters").isJsonArray)
        assertEquals(1, withJobId.getAsJsonArray("chapters").size())
        assertTrue(withJobId.has("jobId"))
        assertEquals("job-0001", withJobId.get("jobId").asString)

        val withoutJobId = buildSubmitJobJson(
            bookUrl = bookUrl,
            bookHash = bookHash,
            bookTitle = bookTitle,
            chapters = listOf(chapterPayload(0)),
            jobId = null,
        )
        assertFalse(withoutJobId.has("jobId"))

        val blankJobId = buildSubmitJobJson(
            bookUrl = bookUrl,
            bookHash = bookHash,
            bookTitle = bookTitle,
            chapters = listOf(chapterPayload(0)),
            jobId = "   ",
        )
        assertFalse(blankJobId.has("jobId"))
    }

    @Test
    fun `buildSubmitJobJson never carries cast drama or style keys`() {
        val json = buildSubmitJobJson(
            bookUrl = bookUrl,
            bookHash = bookHash,
            bookTitle = bookTitle,
            chapters = listOf(chapterPayload(0), chapterPayload(1)),
            jobId = "job-0002",
        )

        val forbiddenKeys = listOf("cast", "defaultVoices", "dramaMode", "stylePreset")
        val chapters = json.getAsJsonArray("chapters")
        for (key in forbiddenKeys) {
            assertFalse("top-level JSON must not contain $key", json.has(key))
            chapters.forEachIndexed { index, element ->
                assertFalse(
                    "chapter $index must not contain $key",
                    element.asJsonObject.has(key),
                )
            }
        }
    }

    @Test
    fun `buildSubmitJobJson serializes every chapter contract field`() {
        val payload = chapterPayload(index = 3, includesTitle = false)
        val json = buildSubmitJobJson(
            bookUrl = bookUrl,
            bookHash = bookHash,
            bookTitle = bookTitle,
            chapters = listOf(payload),
            jobId = "job-0003",
        )

        val chapter = json.getAsJsonArray("chapters")[0].asJsonObject
        assertTrue(chapter.has("chapterTitle"))
        assertEquals(payload.title, chapter.get("chapterTitle").asString)
        assertEquals(payload.chapterIndex, chapter.get("chapterIndex").asInt)
        assertEquals(payload.chapterUrl, chapter.get("chapterUrl").asString)
        assertEquals(
            payload.paragraphs,
            chapter.getAsJsonArray("paragraphs").map { it.asString },
        )
        assertEquals(payload.contentDigest, chapter.get("contentDigest").asString)
        assertFalse(chapter.get("includesTitle").asBoolean)
    }

    // ------------------------------------------------------------------ parseHealthResponse

    @Test
    fun `parseHealthResponse parses full snake case health payload`() {
        val body = """
            {
              "ok": true,
              "service": "breeze-studio",
              "version": "1.2.3",
              "protocol_version": 2,
              "engine_ready": true,
              "auth_required": true,
              "token_valid": true,
              "lan_ips": ["192.168.1.10", " 10.0.0.5 "]
            }
        """.trimIndent()

        val status = parseHealthResponse(body)

        assertTrue(status.ok)
        assertEquals("breeze-studio", status.service)
        assertEquals("1.2.3", status.version)
        assertEquals(2, status.protocolVersion)
        assertTrue(status.engineReady)
        assertTrue(status.authRequired)
        assertTrue(status.tokenValid)
        assertEquals(listOf("192.168.1.10", "10.0.0.5"), status.lanIps)
        assertEquals(body, status.rawBody)
    }

    @Test
    fun `parseHealthResponse reflects required auth with an invalid token`() {
        val status = parseHealthResponse(
            """{"ok": false, "auth_required": true, "token_valid": false}""",
        )

        assertFalse(status.ok)
        assertTrue(status.authRequired)
        assertFalse(status.tokenValid)
    }

    @Test
    fun `parseHealthResponse falls back to safe defaults for missing fields`() {
        val status = parseHealthResponse("""{"status": "ok"}""")

        assertTrue(status.ok)
        assertEquals(1, status.protocolVersion)
        assertFalse(status.engineReady)
        assertFalse(status.authRequired)
        assertTrue(status.tokenValid)
        assertTrue(status.lanIps.isEmpty())
    }

    @Test
    fun `parseHealthResponse degrades safely on invalid or empty body`() {
        val invalidBody = "{not-json"
        val invalid = parseHealthResponse(invalidBody)
        assertFalse(invalid.ok)
        assertEquals(invalidBody, invalid.rawBody)
        assertEquals(1, invalid.protocolVersion)
        assertFalse(invalid.engineReady)
        assertFalse(invalid.authRequired)
        assertTrue(invalid.tokenValid)
        assertTrue(invalid.lanIps.isEmpty())

        val empty = parseHealthResponse("")
        assertFalse(empty.ok)
        assertEquals("", empty.rawBody)
        assertTrue(empty.lanIps.isEmpty())

        val nonObject = parseHealthResponse("[]")
        assertFalse(nonObject.ok)
        assertEquals("[]", nonObject.rawBody)
    }

    // ------------------------------------------------------- classifyRemoteChapterStatus

    @Test
    fun `classifyRemoteChapterStatus maps missing chapter to not submitted`() {
        assertEquals(
            BreezePlaybackState.CHAPTER_NOT_SUBMITTED,
            classifyRemoteChapterStatus(null),
        )
    }

    @Test
    fun `classifyRemoteChapterStatus maps ready with case and whitespace to loading pack`() {
        assertEquals(
            BreezePlaybackState.LOADING_PACK,
            classifyRemoteChapterStatus(remoteStatus("ready")),
        )
        assertEquals(
            BreezePlaybackState.LOADING_PACK,
            classifyRemoteChapterStatus(remoteStatus(" READY ")),
        )
        assertEquals(
            BreezePlaybackState.LOADING_PACK,
            classifyRemoteChapterStatus(remoteStatus("Ready")),
        )
    }

    @Test
    fun `classifyRemoteChapterStatus maps in flight states to synthesizing`() {
        val inFlightStates = listOf("pending", "directing", "synthesizing", "queued", "running")
        for (state in inFlightStates) {
            assertEquals(
                "state=$state",
                BreezePlaybackState.CHAPTER_SYNTHESIZING,
                classifyRemoteChapterStatus(remoteStatus(state)),
            )
        }
        assertEquals(
            BreezePlaybackState.CHAPTER_SYNTHESIZING,
            classifyRemoteChapterStatus(remoteStatus("  Synthesizing ")),
        )
    }

    @Test
    fun `classifyRemoteChapterStatus maps failed and unknown states to error`() {
        assertEquals(
            BreezePlaybackState.ERROR,
            classifyRemoteChapterStatus(remoteStatus("failed")),
        )
        assertEquals(
            BreezePlaybackState.ERROR,
            classifyRemoteChapterStatus(remoteStatus("cancelled")),
        )
        assertEquals(
            BreezePlaybackState.ERROR,
            classifyRemoteChapterStatus(remoteStatus("")),
        )
        assertEquals(
            BreezePlaybackState.ERROR,
            classifyRemoteChapterStatus(remoteStatus("   ")),
        )
    }

    // ------------------------------------------------- engine name and constant contract

    @Test
    fun `breeze engine constants stay stable`() {
        assertEquals("breeze_tts_2", BreezeTtsConfig.ENGINE_ID)
        assertEquals("PC 预制有声书", BreezeTtsConfig.ENGINE_DISPLAY_NAME)
    }

    @Test
    fun `resolveReadAloudEngineName resolves breeze engine display name`() {
        assertEquals(
            BreezeTtsConfig.ENGINE_DISPLAY_NAME,
            resolveReadAloudEngineName(BreezeTtsConfig.ENGINE_ID, "系统默认") { null },
        )
    }

    @Test
    fun `resolveReadAloudEngineName falls back for empty and http engine ids`() {
        assertEquals(
            "系统默认",
            resolveReadAloudEngineName(null, "系统默认") { null },
        )
        assertEquals(
            "系统默认",
            resolveReadAloudEngineName("", "系统默认") { null },
        )
        assertEquals(
            "系统默认",
            resolveReadAloudEngineName("   ", "系统默认") { null },
        )

        val httpName = "在线 HTTP 引擎"
        assertEquals(
            httpName,
            resolveReadAloudEngineName("42", "系统默认") { id ->
                if (id == 42L) httpName else null
            },
        )
        assertEquals(
            "系统默认",
            resolveReadAloudEngineName("42", "系统默认") { null },
        )
    }

    // ---------------------------------------------------- studioRootUrl and applyStudioToken

    @Test
    fun `studioRootUrl strips trailing slashes and version suffix`() {
        assertEquals(
            "http://192.168.1.10:8081",
            studioRootUrl("http://192.168.1.10:8081/v1/"),
        )
        assertEquals(
            "http://192.168.1.10:8081",
            studioRootUrl("http://192.168.1.10:8081/v1"),
        )
        assertEquals(
            "http://192.168.1.10:8081",
            studioRootUrl("http://192.168.1.10:8081/"),
        )
        assertEquals(
            "http://192.168.1.10:8081",
            studioRootUrl("  http://192.168.1.10:8081/v1/  "),
        )
        assertEquals(
            "http://192.168.1.10:8081",
            studioRootUrl("http://192.168.1.10:8081"),
        )
        assertEquals("", studioRootUrl(""))
        assertEquals("", studioRootUrl("   "))
    }

    @Test
    fun `applyStudioToken adds trimmed header only for non blank token`() {
        val withToken = Request.Builder()
            .url("http://192.168.1.10:8081/health")
            .get()
            .let { applyStudioToken(it, "  secret-token  ") }
            .build()
        assertEquals("secret-token", withToken.header("X-Studio-Token"))

        val blankToken = Request.Builder()
            .url("http://192.168.1.10:8081/health")
            .get()
            .let { applyStudioToken(it, "   ") }
            .build()
        assertNull(blankToken.header("X-Studio-Token"))

        val emptyToken = Request.Builder()
            .url("http://192.168.1.10:8081/health")
            .get()
            .let { applyStudioToken(it, "") }
            .build()
        assertNull(emptyToken.header("X-Studio-Token"))
    }

    // --------------------------------------------------------- page mode paragraph mapping

    @Test
    fun `mapLogicalToRuntimeParagraphIndices returns all minus one when nothing matches`() {
        val logical = listOf("第一章 完全不同的开头", "另一段毫不相干的正文")
        val runtime = listOf("运行时第一段完全不同", "运行时第二段也无关")

        val mapping = BreezeContentDigest.mapLogicalToRuntimeParagraphIndices(
            logicalParagraphs = logical,
            runtimeParagraphs = runtime,
        )

        assertEquals(logical.size, mapping.size)
        assertTrue(mapping.none { it >= 0 })
        assertArrayEquals(intArrayOf(-1, -1), mapping)
    }

    // --------------------------------------------------------------------------- helpers

    private fun chapterPayload(
        index: Int,
        includesTitle: Boolean = true,
    ) = StudioChapterSubmitPayload(
        chapterIndex = index,
        chapterUrl = "https://example.com/chapter/$index",
        title = "第${index + 1}章 风起",
        paragraphs = listOf("\u3000\u3000山雨欲来。", "风满楼。"),
        contentDigest = "0123456789abcdef",
        includesTitle = includesTitle,
    )

    private fun remoteStatus(state: String) = StudioChapterStatus(status = state)
}
