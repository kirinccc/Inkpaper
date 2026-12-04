package io.legado.app.inkpaper.tts

import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import splitties.init.appCtx

enum class BreezePlaybackState {
    IDLE,
    LOADING_PACK,          // 正在从 PC 下载本章预制包
    PLAYING,               // 离线包正常播放中
    PC_UNCONFIGURED,       // 未配置 PC Studio 地址且无本地包
    PC_OFFLINE,            // 无法连接到 PC Studio 且无本地包
    CHAPTER_SYNTHESIZING,  // PC 在线，本章正在排队/导演分析/合成中
    CHAPTER_NOT_SUBMITTED, // PC 在线，本章尚未推送合成
    ERROR,                 // 其他读取/解码/鉴权/合成失败异常
}

data class BreezeLiveStatus(
    val state: BreezePlaybackState = BreezePlaybackState.IDLE,
    val isRunning: Boolean = false,
    val isBuffering: Boolean = false,
    val speaker: String = "",
    val emotion: String = "",
    val voiceName: String = "",
    val chapterTitle: String = "",
    val bookHash: String = "",
    val contentDigest: String = "",
    val synthStage: String = "",
    val synthProgress: Float = 0f,
    val completedSegments: Int = 0,
    val totalSegments: Int = 0,
    val message: String? = null,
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
    const val ENGINE_DISPLAY_NAME = "PC 预制有声书"

    private const val KEY_STUDIO_BASE_URL = "breeze_tts_studio_base_url"
    private const val KEY_STUDIO_TOKEN = "breeze_tts_studio_token"
    private const val KEY_SPEED_MULTIPLIER = "breeze_tts_speed_multiplier"
    private const val KEY_WIFI_AUTO_PREFETCH = "breeze_tts_wifi_auto_prefetch"
    private const val KEY_STUDIO_SELECTED_BOOK_URL = "breeze_tts_studio_selected_book_url"

    private val prefs by lazy { appCtx.defaultSharedPreferences }
    private val _configVersion = MutableStateFlow(0)
    val configVersion: StateFlow<Int> = _configVersion.asStateFlow()

    private fun bump() {
        _configVersion.value = _configVersion.value + 1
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

    var speedMultiplier: Float
        get() = prefs.getFloat(KEY_SPEED_MULTIPLIER, 1.0f).coerceIn(0.75f, 2.0f)
        set(value) {
            prefs.edit().putFloat(KEY_SPEED_MULTIPLIER, value.coerceIn(0.75f, 2.0f)).apply()
            bump()
        }

    var wifiAutoPrefetch: Boolean
        get() = prefs.getBoolean(KEY_WIFI_AUTO_PREFETCH, true)
        set(value) {
            prefs.edit().putBoolean(KEY_WIFI_AUTO_PREFETCH, value).apply()
            bump()
        }

    var lastSelectedBookUrl: String
        get() = prefs.getString(KEY_STUDIO_SELECTED_BOOK_URL, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_STUDIO_SELECTED_BOOK_URL, value.trim()).apply()
        }

    fun hasStudioUrl(): Boolean = studioBaseUrl.isNotBlank()
}
