package io.legado.app.inkpaper.tts

import com.google.gson.JsonArray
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
    val includesTitle: Boolean = true,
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

data class StudioHealthStatus(
    val ok: Boolean,
    val service: String = "",
    val version: String = "",
    val protocolVersion: Int = 1,
    val engineReady: Boolean = false,
    val authRequired: Boolean = false,
    val tokenValid: Boolean = true,
    val lanIps: List<String> = emptyList(),
    val rawBody: String = "",
)

/** One book entry returned by the Studio `/api/studio/books` endpoint. */
data class StudioBookSummary(
    val bookHash: String = "",
    val bookUrl: String = "",
    val bookTitle: String = "",
    val total: Int = 0,
    val ready: Int = 0,
    val pending: Int = 0,
    val failed: Int = 0,
    val warnCount: Int = 0,
    val updatedAt: Double = 0.0,
    val diskBytes: Long = 0L,
)

/** Studio returned a non-2xx response; [code] is the HTTP status (401 = bad token). */
class StudioHttpException(val code: Int, message: String) : IOException(message)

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

/** Parse a `/health` body. Pure JVM so it can be unit-tested without Android. */
internal fun parseHealthResponse(body: String): StudioHealthStatus {
    val root = runCatching { JsonParser.parseString(body) }.getOrNull()
        ?.takeIf { it.isJsonObject }
        ?.asJsonObject
        ?: return StudioHealthStatus(ok = false, rawBody = body)
    val okElement = root.get("ok")
    val ok = if (okElement != null && !okElement.isJsonNull) {
        runCatching { okElement.asBoolean }.getOrDefault(false)
    } else {
        jsonString(root, "status").equals("ok", ignoreCase = true)
    }
    val tokenValid = if (root.has("token_valid") || root.has("tokenValid")) {
        jsonBoolean(root, "token_valid", "tokenValid")
    } else {
        true
    }
    val lanIps = when {
        root.get("lan_ips")?.isJsonArray == true -> root.getAsJsonArray("lan_ips")
        root.get("lanIps")?.isJsonArray == true -> root.getAsJsonArray("lanIps")
        else -> JsonArray()
    }.mapNotNull { element ->
        if (!element.isJsonPrimitive) return@mapNotNull null
        runCatching { element.asString }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }
    return StudioHealthStatus(
        ok = ok,
        service = jsonString(root, "service"),
        version = jsonString(root, "version"),
        protocolVersion = jsonInt(root, "protocol_version", "protocolVersion") ?: 1,
        engineReady = jsonBoolean(root, "engine_ready", "engineReady"),
        authRequired = jsonBoolean(root, "auth_required", "authRequired"),
        tokenValid = tokenValid,
        lanIps = lanIps,
        rawBody = body,
    )
}

/**
 * Parse a `/api/studio/books` body. Accepts a top-level array or an object wrapping the
 * array under `books`, `items` or `data`. Pure JVM so it can be unit-tested without Android.
 */
internal fun parseStudioBooksResponse(body: String): List<StudioBookSummary> {
    val root = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return emptyList()
    val array = when {
        root.isJsonArray -> root.asJsonArray
        root.isJsonObject -> {
            val obj = root.asJsonObject
            when {
                obj.get("books")?.isJsonArray == true -> obj.getAsJsonArray("books")
                obj.get("items")?.isJsonArray == true -> obj.getAsJsonArray("items")
                obj.get("data")?.isJsonArray == true -> obj.getAsJsonArray("data")
                else -> return emptyList()
            }
        }
        else -> return emptyList()
    }
    return array.mapNotNull { element ->
        if (element == null || !element.isJsonObject) return@mapNotNull null
        val obj = element.asJsonObject
        val bookHash = jsonString(obj, "bookHash", "book_hash")
        if (bookHash.isBlank()) return@mapNotNull null
        StudioBookSummary(
            bookHash = bookHash,
            bookUrl = jsonString(obj, "bookUrl", "book_url"),
            bookTitle = jsonString(obj, "bookTitle", "book_title"),
            total = jsonInt(obj, "total") ?: 0,
            ready = jsonInt(obj, "ready") ?: 0,
            pending = jsonInt(obj, "pending") ?: 0,
            failed = jsonInt(obj, "failed") ?: 0,
            warnCount = jsonInt(obj, "warnCount", "warn_count") ?: 0,
            updatedAt = jsonDouble(obj, "updatedAt", "updated_at") ?: 0.0,
            diskBytes = jsonLong(obj, "diskBytes", "disk_bytes") ?: 0L,
        )
    }
}

/** Build the `POST /api/studio/jobs` payload: no cast, drama mode or style preset. */
internal fun buildSubmitJobJson(
    bookUrl: String,
    bookHash: String,
    bookTitle: String,
    chapters: List<StudioChapterSubmitPayload>,
    jobId: String? = null,
): JsonObject {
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
            },
        )
    }
    return JsonObject().apply {
        addProperty("bookUrl", bookUrl)
        addProperty("bookHash", bookHash)
        addProperty("bookTitle", bookTitle)
        if (!jobId.isNullOrBlank()) addProperty("jobId", jobId)
        add("chapters", chapterArray)
    }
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
    ): Result<StudioHealthStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) throw IOException("Studio 地址为空")
            val request = applyStudioToken(
                Request.Builder().url("$root/health").get(),
                token,
            ).build()
            probeClient.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (response.code == 401) {
                    throw StudioHttpException(401, "Studio Token 无效，请核对访问令牌")
                }
                if (!response.isSuccessful) {
                    throw StudioHttpException(
                        response.code,
                        "Studio health 失败 (${response.code}): ${body.take(160)}",
                    )
                }
                val status = parseHealthResponse(body)
                if (status.authRequired && !status.tokenValid) {
                    throw StudioHttpException(401, "Studio Token 无效，请核对访问令牌")
                }
                status
            }
        }
    }

    suspend fun submitChapters(
        bookUrl: String,
        bookHash: String,
        bookTitle: String,
        chapters: List<StudioChapterSubmitPayload>,
        studioBaseUrl: String = BreezeTtsConfig.studioBaseUrl,
        token: String = BreezeTtsConfig.studioToken,
    ): Result<StudioJobResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) throw IOException("Studio 地址为空")
            if (chapters.isEmpty()) throw IOException("没有需要提交的章节")
            val payload = buildSubmitJobJson(
                bookUrl = bookUrl,
                bookHash = bookHash,
                bookTitle = bookTitle,
                chapters = chapters,
            )
            val request = applyStudioToken(
                Request.Builder()
                    .url("$root/api/studio/jobs")
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)),
                token,
            ).build()
            transferClient.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    throw StudioHttpException(
                        response.code,
                        "提交离线预制任务失败 (${response.code}): ${body.take(160)}",
                    )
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
                    throw StudioHttpException(
                        response.code,
                        "查询离线章节状态失败 (${response.code})",
                    )
                }
                parseChapterStatuses(body)
            }
        }
    }

    suspend fun listBooks(
        studioBaseUrl: String = BreezeTtsConfig.studioBaseUrl,
        token: String = BreezeTtsConfig.studioToken,
        fastProbe: Boolean = false,
    ): Result<List<StudioBookSummary>> = withContext(Dispatchers.IO) {
        runCatching {
            val root = studioRootUrl(studioBaseUrl)
            if (root.isBlank()) throw IOException("Studio 地址为空")
            val request = applyStudioToken(
                Request.Builder()
                    .url("$root/api/studio/books")
                    .get(),
                token,
            ).build()
            val client = if (fastProbe) probeClient else transferClient
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    throw StudioHttpException(401, "Studio Token 无效，请核对访问令牌")
                }
                if (!response.isSuccessful) {
                    throw StudioHttpException(
                        response.code,
                        "Studio 书籍列表获取失败 (${response.code})",
                    )
                }
                parseStudioBooksResponse(response.body.string())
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
                    else -> throw StudioHttpException(
                        response.code,
                        "下载离线章节包失败 (${response.code}): ${response.body.string().take(160)}",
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

private fun jsonDouble(obj: JsonObject, vararg keys: String): Double? {
    for (key in keys) {
        val element = obj.get(key) ?: continue
        if (element.isJsonNull || !element.isJsonPrimitive) continue
        return runCatching { element.asDouble }.getOrNull()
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
