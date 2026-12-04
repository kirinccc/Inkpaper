package io.legado.app.inkpaper

import android.content.SharedPreferences
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.normalizeLayoutTypographyConfigs
import io.legado.app.inkpaper.design.BookshelfLayoutMode
import io.legado.app.inkpaper.design.InkAppearanceMode
import io.legado.app.inkpaper.design.InkThemeFamily
import io.legado.app.inkpaper.design.InkThemePrefsStore
import io.legado.app.inkpaper.ui.reader.resolveTocScrollTargetIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Phase 7 回归测试：主题偏好迁移、书架布局切换、目录滚动定位与排版参数迁移。
 * 纯 JVM 执行，不依赖 Android 运行时（共享偏好使用内存实现）。
 */
class Phase7RegressionTest {

    // region a) InkThemeFamily / InkAppearanceMode legacy key migration

    @Test
    fun `legacy paper preset migrates to study family`() {
        val prefs = InkThemePrefsStore(prefsOf("selected_preset" to "paper")).prefs.value

        assertEquals(InkThemeFamily.STUDY, prefs.family)
        assertEquals(InkAppearanceMode.SYSTEM, prefs.appearanceMode)
    }

    @Test
    fun `legacy mist preset migrates to gallery family`() {
        val prefs = InkThemePrefsStore(prefsOf("selected_preset" to "mist")).prefs.value

        assertEquals(InkThemeFamily.GALLERY, prefs.family)
    }

    @Test
    fun `legacy dark presets migrate to study family with dark appearance`() {
        listOf("ink_night", "amoled").forEach { preset ->
            val prefs = InkThemePrefsStore(
                prefsOf(
                    "selected_preset" to preset,
                    "follow_system" to false,
                )
            ).prefs.value

            assertEquals("preset=$preset", InkThemeFamily.STUDY, prefs.family)
            assertEquals("preset=$preset", InkAppearanceMode.DARK, prefs.appearanceMode)
        }
    }

    @Test
    fun `follow system flag drives system or light appearance`() {
        val following = InkThemePrefsStore(
            prefsOf(
                "selected_preset" to "paper",
                "follow_system" to true,
            )
        ).prefs.value
        assertEquals(InkAppearanceMode.SYSTEM, following.appearanceMode)

        val fixedLight = InkThemePrefsStore(
            prefsOf(
                "selected_preset" to "paper",
                "follow_system" to false,
            )
        ).prefs.value
        assertEquals(InkAppearanceMode.LIGHT, fixedLight.appearanceMode)
    }

    @Test
    fun `explicit theme family and appearance mode override legacy keys`() {
        val prefs = InkThemePrefsStore(
            prefsOf(
                "theme_family" to "teahouse",
                "appearance_mode" to "dark",
                "selected_preset" to "paper",
                "follow_system" to true,
            )
        ).prefs.value

        assertEquals(InkThemeFamily.TEAHOUSE, prefs.family)
        assertEquals(InkAppearanceMode.DARK, prefs.appearanceMode)
    }

    // endregion

    // region b) BookshelfLayoutMode switching and persistence

    @Test
    fun `legacy bookshelf grid flag maps to layout mode`() {
        val stage = InkThemePrefsStore(prefsOf("bookshelf_grid" to true)).prefs.value
        assertEquals(BookshelfLayoutMode.STUDY_STAGE, stage.bookshelfLayoutMode)

        val feed = InkThemePrefsStore(prefsOf("bookshelf_grid" to false)).prefs.value
        assertEquals(BookshelfLayoutMode.FEED_LIST, feed.bookshelfLayoutMode)
    }

    @Test
    fun `switching to feed list updates prefs and persists new keys`() {
        val sp = InMemorySharedPreferences()
        val store = InkThemePrefsStore(sp)
        assertEquals(BookshelfLayoutMode.STUDY_STAGE, store.prefs.value.bookshelfLayoutMode)

        store.setBookshelfLayoutMode(BookshelfLayoutMode.FEED_LIST)

        assertEquals(BookshelfLayoutMode.FEED_LIST, store.prefs.value.bookshelfLayoutMode)
        assertEquals("feed_list", sp.getString("bookshelf_layout_mode", null))
        assertFalse(sp.getBoolean("bookshelf_grid", true))
        assertEquals(
            BookshelfLayoutMode.FEED_LIST,
            InkThemePrefsStore(sp).prefs.value.bookshelfLayoutMode,
        )
    }

    @Test
    fun `switching back to study stage updates prefs and persistence`() {
        val sp = InMemorySharedPreferences()
        val store = InkThemePrefsStore(sp)
        store.setBookshelfLayoutMode(BookshelfLayoutMode.FEED_LIST)

        store.setBookshelfLayoutMode(BookshelfLayoutMode.STUDY_STAGE)

        assertEquals(BookshelfLayoutMode.STUDY_STAGE, store.prefs.value.bookshelfLayoutMode)
        assertEquals("study_stage", sp.getString("bookshelf_layout_mode", null))
        assertEquals(true, sp.getBoolean("bookshelf_grid", false))
        assertEquals(
            BookshelfLayoutMode.STUDY_STAGE,
            InkThemePrefsStore(sp).prefs.value.bookshelfLayoutMode,
        )
    }

    // endregion

    // region c) TOC scroll positioning

    @Test
    fun `reverse order always scrolls to top`() {
        assertEquals(0, resolveTocScrollTargetIndex(true, (0..20).toList(), 15))
    }

    @Test
    fun `normal order targets three rows above current chapter`() {
        assertEquals(7, resolveTocScrollTargetIndex(false, (0..20).toList(), 10))
    }

    @Test
    fun `normal order clamps to top near the beginning`() {
        assertEquals(0, resolveTocScrollTargetIndex(false, (0..20).toList(), 1))
    }

    @Test
    fun `missing chapter and empty list have no scroll target`() {
        assertNull(resolveTocScrollTargetIndex(false, (0..20).toList(), 99))
        assertNull(resolveTocScrollTargetIndex(false, emptyList(), 0))
        assertNull(resolveTocScrollTargetIndex(true, emptyList(), 0))
    }

    // endregion

    // region d) ReadBookConfig layout typography migration

    @Test
    fun `legacy layout typography migrates while preserving font settings`() {
        val config = ReadBookConfig.Config(
            textSize = 26,
            textFont = "/fonts/custom.ttf",
            layoutTypographyVersion = 0,
            headerPaddingLeft = 4,
            headerPaddingRight = 4,
            headerPaddingTop = 2,
            headerPaddingBottom = 2,
            paddingTop = 4,
            paddingBottom = 2,
            paddingLeft = 8,
            paddingRight = 8,
            showHeaderLine = true,
            showFooterLine = true,
            lineSpacingExtra = 2,
            paragraphSpacing = 2,
            tipColor = 0xFF000000.toInt(),
        )

        normalizeLayoutTypographyConfigs(listOf(config))

        assertEquals(28, config.headerPaddingLeft)
        assertEquals(28, config.headerPaddingRight)
        assertEquals(14, config.headerPaddingTop)
        assertEquals(8, config.headerPaddingBottom)
        assertEquals(16, config.paddingTop)
        assertEquals(14, config.paddingBottom)
        assertEquals(24, config.paddingLeft)
        assertEquals(24, config.paddingRight)
        assertFalse(config.showHeaderLine)
        assertFalse(config.showFooterLine)
        assertEquals(8, config.lineSpacingExtra)
        assertEquals(10, config.paragraphSpacing)
        assertEquals(0xFF8C867A.toInt(), config.tipColor)
        assertEquals(1, config.layoutTypographyVersion)
        assertEquals(26, config.textSize)
        assertEquals("/fonts/custom.ttf", config.textFont)
    }

    @Test
    fun `already migrated layout typography keeps user adjustments`() {
        val config = ReadBookConfig.Config(
            layoutTypographyVersion = 1,
            paddingTop = 21,
            paddingBottom = 22,
            paddingLeft = 23,
            paddingRight = 24,
            headerPaddingLeft = 11,
            headerPaddingRight = 12,
            headerPaddingTop = 13,
            headerPaddingBottom = 14,
            showHeaderLine = true,
            showFooterLine = true,
            lineSpacingExtra = 3,
            paragraphSpacing = 5,
            tipColor = 0xFF112233.toInt(),
        )

        normalizeLayoutTypographyConfigs(listOf(config))

        assertEquals(21, config.paddingTop)
        assertEquals(22, config.paddingBottom)
        assertEquals(23, config.paddingLeft)
        assertEquals(24, config.paddingRight)
        assertEquals(11, config.headerPaddingLeft)
        assertEquals(12, config.headerPaddingRight)
        assertEquals(13, config.headerPaddingTop)
        assertEquals(14, config.headerPaddingBottom)
        assertEquals(true, config.showHeaderLine)
        assertEquals(true, config.showFooterLine)
        assertEquals(3, config.lineSpacingExtra)
        assertEquals(5, config.paragraphSpacing)
        assertEquals(0xFF112233.toInt(), config.tipColor)
        assertEquals(1, config.layoutTypographyVersion)
    }

    // endregion

    private fun prefsOf(vararg entries: Pair<String, Any>): InMemorySharedPreferences =
        InMemorySharedPreferences().also { sp ->
            val editor = sp.edit()
            entries.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    else -> error("Unsupported preference value: $value")
                }
            }
            editor.commit()
        }
}

private class InMemorySharedPreferences : SharedPreferences {

    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values.toMutableMap()

    override fun getString(key: String, defValue: String?): String? =
        values[key] as? String ?: defValue

    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? =
        (values[key] as? Set<*>)?.filterIsInstance<String>()?.toSet() ?: defValues

    override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        values[key] as? Boolean ?: defValue

    override fun contains(key: String): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    private inner class Editor : SharedPreferences.Editor {

        private val updates = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearRequested = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor =
            applyUpdate(key, value)

        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor =
            applyUpdate(key, values)

        override fun putInt(key: String, value: Int): SharedPreferences.Editor =
            applyUpdate(key, value)

        override fun putLong(key: String, value: Long): SharedPreferences.Editor =
            applyUpdate(key, value)

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor =
            applyUpdate(key, value)

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
            applyUpdate(key, value)

        override fun remove(key: String): SharedPreferences.Editor {
            removals += key
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            clearRequested = true
            return this
        }

        override fun commit(): Boolean {
            flush()
            return true
        }

        override fun apply() {
            flush()
        }

        private fun applyUpdate(key: String, value: Any?): SharedPreferences.Editor {
            updates[key] = value
            return this
        }

        private fun flush() {
            if (clearRequested) {
                values.clear()
            }
            removals.forEach { values.remove(it) }
            values.putAll(updates)
        }
    }
}
