package io.legado.app.inkpaper.design

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import splitties.init.appCtx

@Deprecated("Use InkThemeFamily and InkAppearanceMode instead")
enum class InkThemePreset(
    val key: String,
    val label: String,
    val isDark: Boolean,
) {
    PAPER("paper", "素纸", false),
    MIST("mist", "冷雾", false),
    INK_NIGHT("ink_night", "墨夜", true),
    AMOLED("amoled", "纯黑", true);

    companion object {
        fun fromKey(key: String?): InkThemePreset =
            entries.firstOrNull { it.key == key } ?: PAPER
    }
}

enum class InkThemeFamily(val key: String, val label: String, val subtitle: String) {
    STUDY("study", "温润书房", "暖宣纸 · 松烟墨 · 印泥红"),
    GALLERY("gallery", "现代画廊", "清透留白 · 柔投影 · 松林青"),
    TEAHOUSE("teahouse", "旧书店护眼", "暖茶米纸 · 低刺激 · 豆沙绿");

    companion object {
        fun fromKey(key: String?): InkThemeFamily =
            entries.firstOrNull { it.key == key } ?: STUDY
    }
}

enum class InkAppearanceMode(val key: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "日间"),
    DARK("dark", "夜间");

    companion object {
        fun fromKey(key: String?): InkAppearanceMode =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class BookshelfLayoutMode(val key: String, val label: String) {
    STUDY_STAGE("study_stage", "书房视图"),
    FEED_LIST("feed_list", "信息流视图");

    companion object {
        fun fromKey(key: String?): BookshelfLayoutMode =
            entries.firstOrNull { it.key == key } ?: STUDY_STAGE
    }
}

private fun syncAppCompatNightMode(mode: InkAppearanceMode) {
    val nightMode = when (mode) {
        InkAppearanceMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        InkAppearanceMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        InkAppearanceMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
    }
    AppCompatDelegate.setDefaultNightMode(nightMode)
}

data class InkUiPrefs(
    val family: InkThemeFamily = InkThemeFamily.STUDY,
    val appearanceMode: InkAppearanceMode = InkAppearanceMode.SYSTEM,
    val bookshelfLayoutMode: BookshelfLayoutMode = BookshelfLayoutMode.STUDY_STAGE,
    val showContinueCard: Boolean = true,
) {
    val bookshelfGrid: Boolean
        get() = bookshelfLayoutMode == BookshelfLayoutMode.STUDY_STAGE

    val followSystem: Boolean
        get() = appearanceMode == InkAppearanceMode.SYSTEM

    @Suppress("DEPRECATION")
    val darkPreset: InkThemePreset
        get() = InkThemePreset.INK_NIGHT

    @Suppress("DEPRECATION")
    val selectedPreset: InkThemePreset
        get() = when {
            family == InkThemeFamily.GALLERY && appearanceMode == InkAppearanceMode.LIGHT ->
                InkThemePreset.MIST

            appearanceMode == InkAppearanceMode.DARK -> InkThemePreset.INK_NIGHT
            else -> InkThemePreset.PAPER
        }
}

internal class InkThemePrefsStore(private val sp: SharedPreferences) {

    private val _prefs = MutableStateFlow(loadPrefs())
    val prefs: StateFlow<InkUiPrefs> = _prefs.asStateFlow()

    init {
        syncAppCompatNightMode(_prefs.value.appearanceMode)
    }

    @Suppress("DEPRECATION")
    private fun loadPrefs(): InkUiPrefs {
        val family = if (sp.contains(InkThemeController.KEY_THEME_FAMILY)) {
            InkThemeFamily.fromKey(sp.getString(InkThemeController.KEY_THEME_FAMILY, null))
        } else {
            when (sp.getString(InkThemeController.KEY_SELECTED_PRESET, null)) {
                InkThemePreset.PAPER.key -> InkThemeFamily.STUDY
                InkThemePreset.MIST.key -> InkThemeFamily.GALLERY
                InkThemePreset.INK_NIGHT.key, InkThemePreset.AMOLED.key -> InkThemeFamily.STUDY
                else -> InkThemeFamily.STUDY
            }
        }

        val appearanceMode = when {
            sp.contains(InkThemeController.KEY_APPEARANCE_MODE) ->
                InkAppearanceMode.fromKey(
                    sp.getString(InkThemeController.KEY_APPEARANCE_MODE, null)
                )

            sp.contains(InkThemeController.KEY_FOLLOW_SYSTEM) -> {
                if (sp.getBoolean(InkThemeController.KEY_FOLLOW_SYSTEM, true)) {
                    InkAppearanceMode.SYSTEM
                } else {
                    when (sp.getString(InkThemeController.KEY_SELECTED_PRESET, null)) {
                        InkThemePreset.INK_NIGHT.key, InkThemePreset.AMOLED.key ->
                            InkAppearanceMode.DARK

                        else -> InkAppearanceMode.LIGHT
                    }
                }
            }

            else -> InkAppearanceMode.SYSTEM
        }

        val bookshelfLayoutMode = if (sp.contains(InkThemeController.KEY_BOOKSHELF_LAYOUT_MODE)) {
            BookshelfLayoutMode.fromKey(
                sp.getString(InkThemeController.KEY_BOOKSHELF_LAYOUT_MODE, null)
            )
        } else {
            if (sp.getBoolean(InkThemeController.KEY_BOOKSHELF_GRID, true)) {
                BookshelfLayoutMode.STUDY_STAGE
            } else {
                BookshelfLayoutMode.FEED_LIST
            }
        }

        return InkUiPrefs(
            family = family,
            appearanceMode = appearanceMode,
            bookshelfLayoutMode = bookshelfLayoutMode,
            showContinueCard = sp.getBoolean(InkThemeController.KEY_SHOW_CONTINUE_CARD, true),
        )
    }

    fun setThemeFamily(family: InkThemeFamily) {
        _prefs.update { current ->
            sp.edit { putString(InkThemeController.KEY_THEME_FAMILY, family.key) }
            current.copy(family = family)
        }
    }

    fun setAppearanceMode(mode: InkAppearanceMode) {
        _prefs.update { current ->
            sp.edit { putString(InkThemeController.KEY_APPEARANCE_MODE, mode.key) }
            current.copy(appearanceMode = mode)
        }
        syncAppCompatNightMode(mode)
    }

    fun setBookshelfLayoutMode(mode: BookshelfLayoutMode) {
        _prefs.update { current ->
            sp.edit {
                putString(InkThemeController.KEY_BOOKSHELF_LAYOUT_MODE, mode.key)
                putBoolean(
                    InkThemeController.KEY_BOOKSHELF_GRID,
                    mode == BookshelfLayoutMode.STUDY_STAGE,
                )
            }
            current.copy(bookshelfLayoutMode = mode)
        }
    }

    fun setShowContinueCard(show: Boolean) {
        _prefs.update { current ->
            sp.edit { putBoolean(InkThemeController.KEY_SHOW_CONTINUE_CARD, show) }
            current.copy(showContinueCard = show)
        }
    }

    fun isDarkResolved(systemDark: Boolean): Boolean = when (_prefs.value.appearanceMode) {
        InkAppearanceMode.SYSTEM -> systemDark
        InkAppearanceMode.LIGHT -> false
        InkAppearanceMode.DARK -> true
    }

    @Suppress("DEPRECATION")
    fun selectPreset(preset: InkThemePreset) {
        val family = when (preset) {
            InkThemePreset.PAPER -> InkThemeFamily.STUDY
            InkThemePreset.MIST -> InkThemeFamily.GALLERY
            InkThemePreset.INK_NIGHT, InkThemePreset.AMOLED -> InkThemeFamily.STUDY
        }
        val mode = if (preset.isDark) InkAppearanceMode.DARK else InkAppearanceMode.LIGHT
        _prefs.update { current ->
            val updated = current.copy(family = family, appearanceMode = mode)
            sp.edit {
                putString(InkThemeController.KEY_THEME_FAMILY, family.key)
                putString(InkThemeController.KEY_APPEARANCE_MODE, mode.key)
                putBoolean(InkThemeController.KEY_FOLLOW_SYSTEM, false)
                putString(InkThemeController.KEY_SELECTED_PRESET, preset.key)
                if (preset.isDark) {
                    putString(InkThemeController.KEY_DARK_PRESET, preset.key)
                }
            }
            updated
        }
    }

    @Suppress("DEPRECATION")
    fun setFollowSystem(enabled: Boolean) {
        _prefs.update { current ->
            val mode = if (enabled) {
                InkAppearanceMode.SYSTEM
            } else if (current.selectedPreset.isDark) {
                InkAppearanceMode.DARK
            } else {
                InkAppearanceMode.LIGHT
            }
            sp.edit {
                putBoolean(InkThemeController.KEY_FOLLOW_SYSTEM, enabled)
                putString(InkThemeController.KEY_APPEARANCE_MODE, mode.key)
            }
            current.copy(appearanceMode = mode)
        }
    }

    fun setBookshelfGrid(grid: Boolean) {
        setBookshelfLayoutMode(
            if (grid) BookshelfLayoutMode.STUDY_STAGE else BookshelfLayoutMode.FEED_LIST
        )
    }

    @Suppress("DEPRECATION")
    fun resolvePreset(systemDark: Boolean): InkThemePreset {
        val current = _prefs.value
        return when (current.appearanceMode) {
            InkAppearanceMode.SYSTEM ->
                if (systemDark) InkThemePreset.INK_NIGHT else InkThemePreset.PAPER

            InkAppearanceMode.DARK -> InkThemePreset.INK_NIGHT
            InkAppearanceMode.LIGHT -> current.selectedPreset
        }
    }
}

object InkThemeController {

    internal const val PREFS_NAME = "inkpaper_prefs"
    internal const val KEY_THEME_FAMILY = "theme_family"
    internal const val KEY_APPEARANCE_MODE = "appearance_mode"
    internal const val KEY_BOOKSHELF_LAYOUT_MODE = "bookshelf_layout_mode"

    // Legacy keys, kept for downward-compatible migration.
    internal const val KEY_FOLLOW_SYSTEM = "follow_system"
    internal const val KEY_SELECTED_PRESET = "selected_preset"
    internal const val KEY_DARK_PRESET = "dark_preset"
    internal const val KEY_BOOKSHELF_GRID = "bookshelf_grid"
    internal const val KEY_SHOW_CONTINUE_CARD = "show_continue_card"

    private val store by lazy {
        InkThemePrefsStore(appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    }

    val prefs: StateFlow<InkUiPrefs>
        get() = store.prefs

    fun setThemeFamily(family: InkThemeFamily) = store.setThemeFamily(family)

    fun setAppearanceMode(mode: InkAppearanceMode) = store.setAppearanceMode(mode)

    fun setBookshelfLayoutMode(mode: BookshelfLayoutMode) = store.setBookshelfLayoutMode(mode)

    fun setShowContinueCard(show: Boolean) = store.setShowContinueCard(show)

    fun isDarkResolved(systemDark: Boolean): Boolean = store.isDarkResolved(systemDark)

    @Deprecated("Use InkThemeFamily and InkAppearanceMode instead")
    @Suppress("DEPRECATION")
    fun selectPreset(preset: InkThemePreset) = store.selectPreset(preset)

    @Deprecated("Use InkThemeFamily and InkAppearanceMode instead")
    @Suppress("DEPRECATION")
    fun setFollowSystem(enabled: Boolean) = store.setFollowSystem(enabled)

    @Deprecated("Use InkThemeFamily and InkAppearanceMode instead")
    fun setBookshelfGrid(grid: Boolean) = store.setBookshelfGrid(grid)

    @Deprecated("Use InkThemeFamily and InkAppearanceMode instead")
    @Suppress("DEPRECATION")
    fun resolvePreset(systemDark: Boolean): InkThemePreset = store.resolvePreset(systemDark)
}
