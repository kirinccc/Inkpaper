package io.legado.app.inkpaper.tts

import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import splitties.init.appCtx
import java.net.URI

enum class BreezeBackendMode(
    val id: String,
    val label: String,
    val subtitle: String,
) {
    CLOUD("cloud", "云端 Breeze", "官方云端 API，需填写 API Key"),
    LOCAL_STUDIO("local_studio", "本地 Studio", "连接电脑局域网 Breeze Studio，免云端 Key");

    companion object {
        fun fromId(id: String?): BreezeBackendMode {
            return entries.firstOrNull { it.id == id } ?: CLOUD
        }
    }
}

enum class BreezeDramaMode(
    val id: String,
    val label: String,
    val subtitle: String,
) {
    SINGLE_NARRATOR("single", "单人说书", "整段连贯朗读，最省请求"),
    LOCAL_MULTI_VOICE("local_multi", "旁白+对白", "本地引号与语气词规则，零延迟免LLM"),
    AI_DIRECTOR("ai_director", "AI 多角色广播剧", "LLM 识别具名角色与情绪，跨章固定声优");

    companion object {
        fun fromId(id: String?): BreezeDramaMode {
            return entries.firstOrNull { it.id == id } ?: LOCAL_MULTI_VOICE
        }
    }
}

enum class BreezeStylePreset(
    val id: String,
    val label: String,
    val instruction: String,
) {
    DEFAULT("default", "自然叙事", ""),
    SUSPENSE("suspense", "悬疑低沉", "语调低沉克制，节奏沉稳，略带悬疑张力。"),
    XIANXIA("xianxia", "古风说书", "温润沉稳的说书人语气，咬字清晰，古韵悠长。"),
    LIVELY("lively", "轻松明快", "语气轻松自然，富有生机与亲和力。"),
    BEDTIME("bedtime", "睡前轻柔", "声音轻柔舒缓，语速略慢，温暖平静。");

    companion object {
        fun fromId(id: String?): BreezeStylePreset {
            return entries.firstOrNull { it.id == id } ?: DEFAULT
        }
    }
}

enum class BreezeVoiceArchetype(val label: String) {
    NARRATOR("旁白"),
    YOUTH_MALE("青年男"),
    MATURE_MALE("沉稳男"),
    ELDER("长者"),
    YOUTH_FEMALE("少女"),
    MATURE_FEMALE("御姐"),
    GENERAL("通用"),
}

data class BreezeVoiceProfile(
    val voiceId: String,
    val name: String,
    val description: String = "",
    val voiceType: String = "default",
    val gender: String = "U",
    val ageGroup: String = "adult",
    val archetype: BreezeVoiceArchetype = BreezeVoiceArchetype.GENERAL,
    val previewUrl: String? = null,
)

data class BreezeLiveStatus(
    val isRunning: Boolean = false,
    val isBuffering: Boolean = false,
    val speaker: String = "",
    val emotion: String = "",
    val voiceName: String = "",
    val directorBadge: String = "",
    val errorMessage: String? = null,
    val bookHash: String = "",
    val contentDigest: String = "",
    val segmentId: String = "",
    val currentText: String = "",
    val isOfflinePack: Boolean = false,
)

object BreezePlaybackTracker {
    private val _status = MutableStateFlow(BreezeLiveStatus())
    val status: StateFlow<BreezeLiveStatus> = _status.asStateFlow()

    fun update(transform: (BreezeLiveStatus) -> BreezeLiveStatus) {
        while (true) {
            val current = _status.value
            val next = transform(current)
            if (_status.compareAndSet(current, next)) break
        }
    }

    fun reset() {
        _status.value = BreezeLiveStatus()
    }
}

object BreezeTtsConfig {
    const val ENGINE_ID = "breeze_tts_2"
    const val ENGINE_DISPLAY_NAME = "Breeze TTS 2 · 多角色有声剧"
    const val DEFAULT_BASE_URL = "https://api.breeze.blue/v1"
    const val DEFAULT_MODEL_ID = "breeze-tts-2"
    const val DEFAULT_LLM_BASE_URL = "https://api.deepseek.com/v1"
    const val DEFAULT_LLM_MODEL = "deepseek-chat"
    const val DEFAULT_STUDIO_BASE_URL = "http://127.0.0.1:8081"
    const val DEFAULT_LOCAL_MAX_SEGMENT_CHARS = 150

    private const val KEY_BACKEND_MODE = "breeze_tts_backend_mode"
    private const val KEY_STUDIO_BASE_URL = "breeze_tts_studio_base_url"
    private const val KEY_STUDIO_TOKEN = "breeze_tts_studio_token"
    private const val KEY_API_KEY = "breeze_tts_api_key"
    private const val KEY_BASE_URL = "breeze_tts_base_url"
    private const val KEY_MODEL_ID = "breeze_tts_model_id"
    private const val KEY_SPEED_MULTIPLIER = "breeze_tts_speed_multiplier"
    private const val KEY_DRAMA_MODE = "breeze_tts_drama_mode"
    private const val KEY_STYLE_PRESET = "breeze_tts_style_preset"
    private const val KEY_NARRATOR_VOICE_ID = "breeze_tts_narrator_voice_id"
    private const val KEY_MALE_VOICE_ID = "breeze_tts_male_voice_id"
    private const val KEY_FEMALE_VOICE_ID = "breeze_tts_female_voice_id"
    private const val KEY_ELDER_VOICE_ID = "breeze_tts_elder_voice_id"
    private const val KEY_LLM_BASE_URL = "breeze_tts_llm_base_url"
    private const val KEY_LLM_API_KEY = "breeze_tts_llm_api_key"
    private const val KEY_LLM_MODEL = "breeze_tts_llm_model"
    private const val KEY_AUTO_FALLBACK = "breeze_tts_auto_fallback"
    private const val KEY_PREFER_CHAPTER_PACK = "breeze_tts_prefer_chapter_pack"

    private val prefs by lazy { appCtx.defaultSharedPreferences }
    private val _configVersion = MutableStateFlow(0)
    val configVersion: StateFlow<Int> = _configVersion.asStateFlow()

    private fun bump() {
        _configVersion.value = _configVersion.value + 1
    }

    var apiKey: String
        get() = prefs.getString(KEY_API_KEY, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_API_KEY, value.trim()).apply()
            bump()
        }

    var baseUrl: String
        get() = prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL)?.trim().takeUnless { it.isNullOrEmpty() }
            ?: DEFAULT_BASE_URL
        set(value) {
            val normalized = value.trim().ifEmpty { DEFAULT_BASE_URL }
            prefs.edit().putString(KEY_BASE_URL, normalized).apply()
            bump()
        }

    var backendMode: BreezeBackendMode
        get() = BreezeBackendMode.fromId(prefs.getString(KEY_BACKEND_MODE, BreezeBackendMode.CLOUD.id))
        set(value) {
            prefs.edit().putString(KEY_BACKEND_MODE, value.id).apply()
            bump()
        }

    var studioBaseUrl: String
        get() = prefs.getString(KEY_STUDIO_BASE_URL, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_STUDIO_BASE_URL, value.trim()).apply()
            bump()
        }

    var studioToken: String
        get() = prefs.getString(KEY_STUDIO_TOKEN, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_STUDIO_TOKEN, value.trim()).apply()
            bump()
        }

    var modelId: String
        get() = prefs.getString(KEY_MODEL_ID, DEFAULT_MODEL_ID)?.trim().takeUnless { it.isNullOrEmpty() }
            ?: DEFAULT_MODEL_ID
        set(value) {
            val normalized = value.trim().ifEmpty { DEFAULT_MODEL_ID }
            prefs.edit().putString(KEY_MODEL_ID, normalized).apply()
            bump()
        }

    var speedMultiplier: Float
        get() = prefs.getFloat(KEY_SPEED_MULTIPLIER, 1.0f).coerceIn(0.75f, 2.0f)
        set(value) {
            prefs.edit().putFloat(KEY_SPEED_MULTIPLIER, value.coerceIn(0.75f, 2.0f)).apply()
            bump()
        }

    var dramaMode: BreezeDramaMode
        get() = BreezeDramaMode.fromId(prefs.getString(KEY_DRAMA_MODE, BreezeDramaMode.LOCAL_MULTI_VOICE.id))
        set(value) {
            prefs.edit().putString(KEY_DRAMA_MODE, value.id).apply()
            bump()
        }

    var stylePreset: BreezeStylePreset
        get() = BreezeStylePreset.fromId(prefs.getString(KEY_STYLE_PRESET, BreezeStylePreset.DEFAULT.id))
        set(value) {
            prefs.edit().putString(KEY_STYLE_PRESET, value.id).apply()
            bump()
        }

    var narratorVoiceId: String
        get() = prefs.getString(KEY_NARRATOR_VOICE_ID, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_NARRATOR_VOICE_ID, value.trim()).apply()
            bump()
        }

    var maleVoiceId: String
        get() = prefs.getString(KEY_MALE_VOICE_ID, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_MALE_VOICE_ID, value.trim()).apply()
            bump()
        }

    var femaleVoiceId: String
        get() = prefs.getString(KEY_FEMALE_VOICE_ID, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_FEMALE_VOICE_ID, value.trim()).apply()
            bump()
        }

    var elderVoiceId: String
        get() = prefs.getString(KEY_ELDER_VOICE_ID, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_ELDER_VOICE_ID, value.trim()).apply()
            bump()
        }

    var llmBaseUrl: String
        get() = prefs.getString(KEY_LLM_BASE_URL, DEFAULT_LLM_BASE_URL)?.trim()
            .takeUnless { it.isNullOrEmpty() } ?: DEFAULT_LLM_BASE_URL
        set(value) {
            val normalized = value.trim().ifEmpty { DEFAULT_LLM_BASE_URL }
            prefs.edit().putString(KEY_LLM_BASE_URL, normalized).apply()
            bump()
        }

    var llmApiKey: String
        get() = prefs.getString(KEY_LLM_API_KEY, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LLM_API_KEY, value.trim()).apply()
            bump()
        }

    var llmModel: String
        get() = prefs.getString(KEY_LLM_MODEL, DEFAULT_LLM_MODEL)?.trim()
            .takeUnless { it.isNullOrEmpty() } ?: DEFAULT_LLM_MODEL
        set(value) {
            val normalized = value.trim().ifEmpty { DEFAULT_LLM_MODEL }
            prefs.edit().putString(KEY_LLM_MODEL, normalized).apply()
            bump()
        }

    var autoFallbackOnCreditExhausted: Boolean
        get() = prefs.getBoolean(KEY_AUTO_FALLBACK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_FALLBACK, value).apply()
            bump()
        }

    var preferChapterPack: Boolean
        get() = prefs.getBoolean(KEY_PREFER_CHAPTER_PACK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_PREFER_CHAPTER_PACK, value).apply()
            bump()
        }

    fun hasApiKey(): Boolean = apiKey.isNotBlank()

    fun hasLlmConfig(): Boolean = llmApiKey.isNotBlank() && llmBaseUrl.isNotBlank() && llmModel.isNotBlank()

    fun isLocalStudioMode(): Boolean = backendMode == BreezeBackendMode.LOCAL_STUDIO

    fun effectiveApiBaseUrl(): String {
        if (isLocalStudioMode() && studioBaseUrl.isNotBlank()) {
            val normalized = studioBaseUrl.trimEnd('/')
            return if (normalized.endsWith("/v1")) normalized else "$normalized/v1"
        }
        return baseUrl
    }

    fun effectiveMaxSegmentChars(): Int {
        return if (isLocalStudioMode() || isLanHttpUrl(baseUrl)) {
            DEFAULT_LOCAL_MAX_SEGMENT_CHARS
        } else {
            BreezeScriptParser.MAX_BREEZE_TEXT_CHARS
        }
    }

    fun canStartPlayback(hasOfflinePack: Boolean = false): Boolean {
        return hasOfflinePack ||
            hasApiKey() ||
            (isLocalStudioMode() && studioBaseUrl.isNotBlank()) ||
            isLanHttpUrl(baseUrl)
    }

    /**
     * Pure JVM implementation (no Android `android.net.Uri`) so unit tests can exercise it directly.
     * Returns true only for plain HTTP URLs pointing at localhost / loopback / private LAN / Tailscale hosts.
     */
    fun isLanHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("http", ignoreCase = true)) return false
        val rawHost = uri.host?.trim().orEmpty()
        if (rawHost.isEmpty()) return false
        val host = rawHost.lowercase().removePrefix("[").removeSuffix("]")
        if (host == "localhost" || host == "::1") return true
        return isPrivateIpv4(host)
    }

    private fun isPrivateIpv4(host: String): Boolean {
        val octets = host.split('.')
        if (octets.size != 4) return false
        val parts = octets.map { it.toIntOrNull() ?: return false }
        if (parts.any { it !in 0..255 }) return false
        val first = parts[0]
        val second = parts[1]
        return when {
            first == 127 -> true
            first == 10 -> true
            first == 192 && second == 168 -> true
            first == 172 && second in 16..31 -> true
            first == 100 && second in 64..127 -> true
            else -> false
        }
    }
}
