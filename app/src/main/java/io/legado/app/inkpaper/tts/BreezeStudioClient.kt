package io.legado.app.inkpaper.tts

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.utils.GSON
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class StudioChapterSubmitPayload(
    val chapterIndex: Int,
    val chapterUrl: String,
    val title: String,
    val paragraphs: List<String>,
    val contentDigest: String,
    val includesTitle: Boolean,
    val dramaMode: String,
    val stylePreset: String,
)

data class StudioChapterStatus(
    val contentDigest: String = "",
    val chapterIndex: Int = 0,
    val chapterUrl: String = "",
    val chapterTitle: String = "",
    val status: String = "",
    val progress: Float = 0f,
    val totalSegments: Int = 0,
    val completedSegments: Int = 0,
    val packVersion: Long = 0L,
    val warnCount: Int = 0,
    val errorMessage: String = "",
)

data class StudioJobResponse(
    val jobId: String = "",
    val bookHash: String = "",
    val chapters: List<StudioChapterStatus> = emptyList(),
)

data class StudioSegmentRegenResult(
    val packVersion: Long,
    val warnCount: Int,
    val segment: ChapterPackSegment,
    val opusBytes: ByteArray,
)

data class StudioCastSyncResult(
    val cast: List<CharacterCastEntry>,
    val pronunciationMap: Map<String, String>,
)

/** Normalise a user-entered Studio URL: trim trailing slashes and a trailing `/v1`. */
fun studioRootUrl(rawUrl: String): String {
    var trimmed = rawUrl.trim()
    while (trimmed.endsWith("/")) {
        trimmed = trimmed.dropLast(1)
    }
    if (trimmed.endsWith("/v1")) {
        trimmed = trimmed.dropLast(3)
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.dropLast(1)
        }
    }
    return trimmed
}

/** Attach the optional Studio access token header. */
fun applyStudioToken(builder: Request.Builder, token: String): Request.Builder {
    if (token.isNotBlank()) {
        builder.header("X-Studio-Token", token.trim())
    }
    return builder
}

/**
 * LAN client for the PC Breeze Studio Stage-2 endpoints.
 *
 * Uses dedicated OkHttp clients instead of the app-wide [io.legado.app.help.http.okHttpClient],
 * because the global client may be backed by Cronet and/or carry interceptors that break
 * plain-HTTP LAN requests.
 */
object BreezeStudioClient {

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    /** Pause durations commonly used by pack manifests, pre-cached for offline playback. */
    private val COMMON_SILENCE_OPUS_DURATIONS = listOf(120, 180, 320, 800)

    private val probeClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(2000, TimeUnit.MILLISECONDS)
        .callTimeout(2500, TimeUnit.MILLISECONDS)
        .connectionSpecs(listOf(ConnectionSpec.CLEARTEXT, ConnectionSpec.MODERN_TLS))
        .build()

    private val transferClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .connectionSpecs(listOf(ConnectionSpec.CLEARTEXT, ConnectionSpec.MODERN_TLS))
        .build()

    suspend fun checkHealth(
        studioBaseUrl: String = BreezeTtsConfig.studioBaseUrl,
        token: String = BreezeTtsConfig.studioToken,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) throw IOException("Studio 地址为空")
            val request = applyStudioToken(
                Request.Builder().url("$root/health").get(),
                token,
            ).build()
            probeClient.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    throw IOException("Studio health 失败 (${response.code})")
                }
                body
            }
        }
    }

    suspend fun submitChapters(
        bookUrl: String,
        bookHash: String,
        bookTitle: String,
        cast: List<CharacterCastEntry>,
        chapters: List<StudioChapterSubmitPayload>,
        defaultVoices: Map<String, String>,
        studioBaseUrl: String = BreezeTtsConfig.studioBaseUrl,
        token: String = BreezeTtsConfig.studioToken,
    ): Result<StudioJobResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) throw IOException("Studio 地址为空")
            if (chapters.isEmpty()) throw IOException("没有需要提交的章节")
            val chapterArray = JsonArray()
            for (chapter in chapters) {
                chapterArray.add(
                    JsonObject().apply {
                        addProperty("chapterIndex", chapter.chapterIndex)
                        addProperty("chapterUrl", chapter.chapterUrl)
                        addProperty("title", chapter.title)
                        addProperty("chapterTitle", chapter.title)
                        add("paragraphs", GSON.toJsonTree(chapter.paragraphs))
                        addProperty("contentDigest", chapter.contentDigest)
                        addProperty("includesTitle", chapter.includesTitle)
                        addProperty("dramaMode", chapter.dramaMode)
                        addProperty("stylePreset", chapter.stylePreset)
                    },
                )
            }
            val firstChapter = chapters.first()
            val payload = JsonObject().apply {
                addProperty("bookUrl", bookUrl)
                addProperty("bookHash", bookHash)
                addProperty("bookTitle", bookTitle)
                addProperty("dramaMode", firstChapter.dramaMode)
                addProperty("stylePreset", firstChapter.stylePreset)
                add("cast", GSON.toJsonTree(cast))
                add("defaultVoices", GSON.toJsonTree(defaultVoices))
                add("chapters", chapterArray)
            }
            val request = applyStudioToken(
                Request.Builder()
                    .url("$root/api/studio/jobs")
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)),
                token,
            ).build()
            transferClient.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    throw IOException("提交离线预制任务失败 (${response.code}): ${body.take(160)}")
                }
                val parsed = GSON.fromJson(body, StudioJobResponse::class.java)
                    ?: throw IOException("Studio 返回了空任务响应")
                parsed
            }
        }
    }

    suspend fun getBookChaptersStatus(
        bookHash: String,
        studioBaseUrl: String = BreezeTtsConfig.studioBaseUrl,
        token: String = BreezeTtsConfig.studioToken,
        fastProbe: Boolean = false,
    ): Result<List<StudioChapterStatus>> = withContext(Dispatchers.IO) {
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) throw IOException("Studio 地址为空")
            val request = applyStudioToken(
                Request.Builder()
                    .url("$root/api/studio/books/$bookHash/chapters")
                    .get(),
                token,
            ).build()
            val client = if (fastProbe) probeClient else transferClient
            client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    throw IOException("查询离线章节状态失败 (${response.code})")
                }
                parseChapterStatuses(body)
            }
        }
    }

    suspend fun downloadChapterPack(
        bookHash: String,
        contentDigest: String,
        knownPackVersion: Long = 0L,
        studioBaseUrl: String = BreezeTtsConfig.studioBaseUrl,
        token: String = BreezeTtsConfig.studioToken,
        store: BreezeChapterPackStore = BreezeChapterPackStore.instance,
    ): Result<ChapterAudioPack?> = withContext(Dispatchers.IO) {
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) throw IOException("Studio 地址为空")
            val builder = Request.Builder()
                .url("$root/api/studio/packs/$bookHash/$contentDigest.zip")
                .get()
            if (knownPackVersion > 0L) {
                builder.header("If-None-Match", "\"$knownPackVersion\"")
            }
            val request = applyStudioToken(builder, token).build()
            val pack = transferClient.newCall(request).execute().use { response ->
                when (response.code) {
                    304 -> null
                    200 -> response.body.byteStream().use { stream ->
                        store.savePackFromZip(bookHash, contentDigest, stream)
                    }
                    else -> throw IOException(
                        "下载离线章节包失败 (${response.code}): ${response.body.string().take(160)}"
                    )
                }
            }
            if (pack != null) {
                // Best-effort: cache the common pause files now so later offline playback
                // uses 48 kHz `.opus` silence without any network probe.
                runCatching {
                    for (durationMs in COMMON_SILENCE_OPUS_DURATIONS) {
                        if (store.getSilenceOpusFile(durationMs) == null) {
                            getOrFetchSilenceOpus(
                                durationMs = durationMs,
                                studioBaseUrl = studioBaseUrl,
                                token = token,
                                store = store,
                            )
                        }
                    }
                }
            }
            pack
        }
    }

    /** Re-synthesise a single pack segment and download the refreshed `.opus` bytes. */
    suspend fun regenerateSegment(
        bookHash: String,
        contentDigest: String,
        segmentId: String,
        speaker: String? = null,
        voiceId: String? = null,
        emotion: String? = null,
        vocalTag: String? = null,
        ttsText: String? = null,
        seed: Int? = null,
        studioBaseUrl: String = BreezeTtsConfig.studioBaseUrl,
        token: String = BreezeTtsConfig.studioToken,
    ): Result<StudioSegmentRegenResult> = withContext(Dispatchers.IO) {
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) throw IOException("Studio 地址为空")
            if (bookHash.isBlank() || contentDigest.isBlank() || segmentId.isBlank()) {
                throw IOException("重生成参数不完整")
            }
            val payload = JsonObject().apply {
                speaker?.let { addProperty("speaker", it) }
                voiceId?.let { addProperty("voiceId", it) }
                emotion?.let { addProperty("emotion", it) }
                vocalTag?.let { addProperty("vocalTag", it) }
                ttsText?.let { addProperty("ttsText", it) }
                seed?.let { addProperty("seed", it) }
            }
            val regenRequest = applyStudioToken(
                Request.Builder()
                    .url("$root/api/studio/packs/$bookHash/$contentDigest/segments/$segmentId/regen")
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)),
                token,
            ).build()
            val responseBody = transferClient.newCall(regenRequest).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    throw IOException("重生成单句失败 (${response.code}): ${body.take(160)}")
                }
                body
            }
            val parsed = parseSegmentRegenBody(responseBody, root, bookHash, contentDigest, segmentId)
            val audioRequest = applyStudioToken(
                Request.Builder().url(parsed.audioUrl).get(),
                token,
            ).build()
            val opusBytes = transferClient.newCall(audioRequest).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("下载重生成单句失败 (${response.code})")
                }
                response.body.bytes()
            }
            if (opusBytes.isEmpty()) throw IOException("Studio 返回了空单句音频")
            StudioSegmentRegenResult(
                packVersion = parsed.packVersion,
                warnCount = parsed.warnCount,
                segment = parsed.segment,
                opusBytes = opusBytes,
            )
        }
    }

    suspend fun getBookCast(
        bookHash: String,
        studioBaseUrl: String = BreezeTtsConfig.studioBaseUrl,
        token: String = BreezeTtsConfig.studioToken,
    ): Result<StudioCastSyncResult> = withContext(Dispatchers.IO) {
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) throw IOException("Studio 地址为空")
            if (bookHash.isBlank()) throw IOException("bookHash 为空")
            val request = applyStudioToken(
                Request.Builder()
                    .url("$root/api/studio/books/$bookHash/cast")
                    .get(),
                token,
            ).build()
            transferClient.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    throw IOException("获取 Studio 卡司失败 (${response.code}): ${body.take(160)}")
                }
                parseCastPayload(body)
            }
        }
    }

    suspend fun syncBookCast(
        bookHash: String,
        bookUrl: String,
        cast: List<CharacterCastEntry>,
        pronunciationMap: Map<String, String> = emptyMap(),
        studioBaseUrl: String = BreezeTtsConfig.studioBaseUrl,
        token: String = BreezeTtsConfig.studioToken,
    ): Result<StudioCastSyncResult> = withContext(Dispatchers.IO) {
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) throw IOException("Studio 地址为空")
            if (bookHash.isBlank()) throw IOException("bookHash 为空")
            val castArray = JsonArray()
            cast.forEach { castArray.add(castEntryToJson(it)) }
            val payload = JsonObject().apply {
                addProperty("bookHash", bookHash)
                addProperty("bookUrl", bookUrl)
                add("cast", castArray)
                add("pronunciationMap", GSON.toJsonTree(pronunciationMap))
            }
            val request = applyStudioToken(
                Request.Builder()
                    .url("$root/api/studio/books/$bookHash/cast")
                    .put(payload.toString().toRequestBody(JSON_MEDIA_TYPE)),
                token,
            ).build()
            transferClient.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    throw IOException("同步 Studio 卡司失败 (${response.code}): ${body.take(160)}")
                }
                parseCastPayload(body)
            }
        }
    }

    private data class ParsedSegmentRegen(
        val packVersion: Long,
        val warnCount: Int,
        val segment: ChapterPackSegment,
        val audioUrl: String,
    )

    private fun parseSegmentRegenBody(
        body: String,
        root: String,
        bookHash: String,
        contentDigest: String,
        segmentId: String,
    ): ParsedSegmentRegen {
        val rootObj = runCatching { JsonParser.parseString(body) }.getOrNull()
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: throw IOException("Studio 返回了无效重生成响应")
        val packVersion = jsonLong(rootObj, "packVersion") ?: 0L
        val warnCount = jsonInt(rootObj, "warnCount") ?: 0
        val segment = rootObj.get("segment")
            ?.takeIf { it.isJsonObject }
            ?.let { element ->
                runCatching { GSON.fromJson(element, ChapterPackSegment::class.java) }.getOrNull()
            }
            ?: throw IOException("Studio 重生成响应缺少 segment")
        val fallbackUrl = "$root/api/studio/packs/$bookHash/$contentDigest" +
            "/segments/$segmentId.opus?v=$packVersion"
        val audioUrl = resolveStudioUrl(
            root = root,
            rawUrl = jsonString(rootObj, "segmentAudioUrl"),
            fallback = fallbackUrl,
        )
        return ParsedSegmentRegen(
            packVersion = packVersion,
            warnCount = warnCount,
            segment = segment,
            audioUrl = audioUrl,
        )
    }

    private fun resolveStudioUrl(root: String, rawUrl: String, fallback: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return fallback
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        return if (trimmed.startsWith("/")) "$root$trimmed" else "$root/$trimmed"
    }

    private fun parseCastPayload(body: String): StudioCastSyncResult {
        val root = runCatching { JsonParser.parseString(body) }.getOrNull()
            ?: throw IOException("Studio 返回了无效卡司响应")
        val rootObj = if (root.isJsonObject) root.asJsonObject else JsonObject()
        val castArray = when {
            root.isJsonArray -> root.asJsonArray
            rootObj.get("cast")?.isJsonArray == true -> rootObj.getAsJsonArray("cast")
            rootObj.get("entries")?.isJsonArray == true -> rootObj.getAsJsonArray("entries")
            else -> JsonArray()
        }
        val cast = castArray.mapNotNull { element ->
            runCatching { parseCastEntry(element) }.getOrNull()
        }
        val pronunciationMap = LinkedHashMap<String, String>()
        val pronunciationElement = rootObj.get("pronunciationMap")
        if (pronunciationElement != null && pronunciationElement.isJsonObject) {
            for (entry in pronunciationElement.asJsonObject.entrySet()) {
                val key = entry.key
                val element = entry.value ?: continue
                if (key.isBlank() || element.isJsonNull) continue
                pronunciationMap[key] = runCatching { element.asString }.getOrDefault("")
            }
        }
        return StudioCastSyncResult(cast = cast, pronunciationMap = pronunciationMap)
    }

    private fun parseCastEntry(element: JsonElement): CharacterCastEntry? {
        if (!element.isJsonObject) return null
        val obj = element.asJsonObject
        val name = jsonString(obj, "name").trim()
        if (name.isEmpty()) return null
        val aliases = obj.get("aliases")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { alias ->
                if (!alias.isJsonPrimitive) return@mapNotNull null
                alias.asString.trim().takeIf { it.isNotEmpty() }
            }
            .orEmpty()
        return CharacterCastEntry(
            name = name,
            aliases = aliases,
            gender = jsonString(obj, "gender").ifBlank { "U" },
            ageGroup = jsonString(obj, "ageGroup").ifBlank { "adult" },
            persona = jsonString(obj, "persona"),
            voiceId = jsonString(obj, "voiceId", "voice_id"),
            voiceName = jsonString(obj, "voiceName"),
            lockedByUser = jsonBoolean(obj, "lockedByUser"),
            lineCount = jsonInt(obj, "lineCount") ?: 0,
            lastSeenChapterIndex = jsonInt(obj, "lastSeenChapterIndex") ?: -1,
        )
    }

    /** Serialise a cast entry with both spellings the PC Studio accepts. */
    private fun castEntryToJson(entry: CharacterCastEntry): JsonObject = JsonObject().apply {
        addProperty("name", entry.name)
        add("aliases", GSON.toJsonTree(entry.aliases))
        addProperty("gender", entry.gender)
        addProperty("ageGroup", entry.ageGroup)
        addProperty("persona", entry.persona)
        addProperty("voiceId", entry.voiceId)
        addProperty("voice_id", entry.voiceId)
        addProperty("voiceName", entry.voiceName)
        addProperty("lockedByUser", entry.lockedByUser)
        addProperty("lineCount", entry.lineCount)
        addProperty("lastSeenChapterIndex", entry.lastSeenChapterIndex)
    }

    private fun jsonString(obj: JsonObject, vararg keys: String): String {
        for (key in keys) {
            val element = obj.get(key) ?: continue
            if (element.isJsonNull || !element.isJsonPrimitive) continue
            return runCatching { element.asString }.getOrDefault("")
        }
        return ""
    }

    private fun jsonInt(obj: JsonObject, vararg keys: String): Int? {
        for (key in keys) {
            val element = obj.get(key) ?: continue
            if (element.isJsonNull || !element.isJsonPrimitive) continue
            return runCatching { element.asInt }.getOrNull()
        }
        return null
    }

    private fun jsonLong(obj: JsonObject, vararg keys: String): Long? {
        for (key in keys) {
            val element = obj.get(key) ?: continue
            if (element.isJsonNull || !element.isJsonPrimitive) continue
            return runCatching { element.asLong }.getOrNull()
        }
        return null
    }

    private fun jsonBoolean(obj: JsonObject, vararg keys: String): Boolean {
        for (key in keys) {
            val element = obj.get(key) ?: continue
            if (element.isJsonNull || !element.isJsonPrimitive) continue
            return runCatching { element.asBoolean }.getOrDefault(false)
        }
        return false
    }

    suspend fun getOrFetchSilenceOpus(
        durationMs: Int,
        studioBaseUrl: String = BreezeTtsConfig.studioBaseUrl,
        token: String = BreezeTtsConfig.studioToken,
        store: BreezeChapterPackStore = BreezeChapterPackStore.instance,
    ): File? = withContext(Dispatchers.IO) {
        if (durationMs <= 0) return@withContext null
        store.getSilenceOpusFile(durationMs)?.let { return@withContext it }
        if (studioBaseUrl.isBlank()) return@withContext null
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) return@runCatching null
            val request = applyStudioToken(
                Request.Builder().url("$root/api/studio/silence/$durationMs.opus").get(),
                token,
            ).build()
            probeClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val bytes = response.body.bytes()
                if (bytes.isEmpty()) return@runCatching null
                store.saveSilenceOpus(durationMs, bytes)
            }
        }.getOrNull()
    }

    private fun parseChapterStatuses(body: String): List<StudioChapterStatus> {
        val root = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return emptyList()
        val array = when {
            root.isJsonArray -> root.asJsonArray
            root.isJsonObject -> {
                val obj = root.asJsonObject
                when {
                    obj.has("chapters") && obj.get("chapters").isJsonArray ->
                        obj.getAsJsonArray("chapters")
                    obj.has("items") && obj.get("items").isJsonArray ->
                        obj.getAsJsonArray("items")
                    obj.has("data") && obj.get("data").isJsonArray ->
                        obj.getAsJsonArray("data")
                    else -> JsonArray()
                }
            }
            else -> JsonArray()
        }
        return array.mapNotNull { element ->
            runCatching {
                GSON.fromJson(element, StudioChapterStatus::class.java)
            }.getOrNull()
        }
    }
}
