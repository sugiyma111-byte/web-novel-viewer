package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class AppThemeMode(val id: String, val label: String, val description: String) {
    KINARI("kinari", "生成り", "紙の文庫本のような温かみ"),
    WHITE("white", "白紙", "明るくすっきりした白紙面"),
    DARK("dark", "夜読", "目に優しい落ち着いた暗色");

    companion object {
        fun fromId(id: String?): AppThemeMode = entries.firstOrNull { it.id == id } ?: KINARI
    }
}

enum class ReaderFontStyle(val id: String, val label: String) {
    MINCHO("mincho", "しっぽり明朝"),
    GOTHIC("gothic", "Noto Sans JP（ゴシック）");

    companion object {
        fun fromId(id: String?): ReaderFontStyle = entries.firstOrNull { it.id == id } ?: MINCHO
    }
}

data class ReaderPreferences(
    val themeMode: AppThemeMode = AppThemeMode.KINARI,
    val fontStyle: ReaderFontStyle = ReaderFontStyle.MINCHO,
    val fontSizeSp: Float = 17f,
    val lineHeightMultiplier: Float = 1.85f,
    val horizontalPaddingDp: Int = 22,
    val showRuby: Boolean = true,
    val showPrefaceAfterword: Boolean = true,
    val keepScreenOn: Boolean = false
)

private val Context.readerDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "shiori_bunko_preferences"
)

class ReaderPreferencesRepository(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val FONT_STYLE = stringPreferencesKey("font_style")
        val FONT_SIZE_SP = floatPreferencesKey("font_size_sp")
        val LINE_HEIGHT_MULT = floatPreferencesKey("line_height_multiplier")
        val HORIZONTAL_PADDING_DP = intPreferencesKey("horizontal_padding_dp")
        val SHOW_RUBY = booleanPreferencesKey("show_ruby")
        val SHOW_PREFACE_AFTERWORD = booleanPreferencesKey("show_preface_afterword")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
    }

    val preferencesFlow: Flow<ReaderPreferences> = context.readerDataStore.data.map { prefs ->
        ReaderPreferences(
            themeMode = AppThemeMode.fromId(prefs[Keys.THEME_MODE]),
            fontStyle = ReaderFontStyle.fromId(prefs[Keys.FONT_STYLE]),
            fontSizeSp = (prefs[Keys.FONT_SIZE_SP] ?: 17f).coerceIn(13f, 26f),
            lineHeightMultiplier = (prefs[Keys.LINE_HEIGHT_MULT] ?: 1.85f).coerceIn(1.4f, 2.4f),
            horizontalPaddingDp = (prefs[Keys.HORIZONTAL_PADDING_DP] ?: 22).coerceIn(12, 40),
            showRuby = prefs[Keys.SHOW_RUBY] ?: true,
            showPrefaceAfterword = prefs[Keys.SHOW_PREFACE_AFTERWORD] ?: true,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: false
        )
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.readerDataStore.edit { it[Keys.THEME_MODE] = mode.id }
    }

    suspend fun setFontStyle(style: ReaderFontStyle) {
        context.readerDataStore.edit { it[Keys.FONT_STYLE] = style.id }
    }

    suspend fun setFontSizeSp(size: Float) {
        context.readerDataStore.edit { it[Keys.FONT_SIZE_SP] = size.coerceIn(13f, 26f) }
    }

    suspend fun setLineHeightMultiplier(multiplier: Float) {
        context.readerDataStore.edit { it[Keys.LINE_HEIGHT_MULT] = multiplier.coerceIn(1.4f, 2.4f) }
    }

    suspend fun setHorizontalPaddingDp(paddingDp: Int) {
        context.readerDataStore.edit { it[Keys.HORIZONTAL_PADDING_DP] = paddingDp.coerceIn(12, 40) }
    }

    suspend fun setShowRuby(show: Boolean) {
        context.readerDataStore.edit { it[Keys.SHOW_RUBY] = show }
    }

    suspend fun setShowPrefaceAfterword(show: Boolean) {
        context.readerDataStore.edit { it[Keys.SHOW_PREFACE_AFTERWORD] = show }
    }

    suspend fun setKeepScreenOn(keepOn: Boolean) {
        context.readerDataStore.edit { it[Keys.KEEP_SCREEN_ON] = keepOn }
    }

    suspend fun getCurrentPreferences(): ReaderPreferences = preferencesFlow.first()

    suspend fun restorePreferences(prefs: ReaderPreferences) {
        context.readerDataStore.edit {
            it[Keys.THEME_MODE] = prefs.themeMode.id
            it[Keys.FONT_STYLE] = prefs.fontStyle.id
            it[Keys.FONT_SIZE_SP] = prefs.fontSizeSp.coerceIn(13f, 26f)
            it[Keys.LINE_HEIGHT_MULT] = prefs.lineHeightMultiplier.coerceIn(1.4f, 2.4f)
            it[Keys.HORIZONTAL_PADDING_DP] = prefs.horizontalPaddingDp.coerceIn(12, 40)
            it[Keys.SHOW_RUBY] = prefs.showRuby
            it[Keys.SHOW_PREFACE_AFTERWORD] = prefs.showPrefaceAfterword
            it[Keys.KEEP_SCREEN_ON] = prefs.keepScreenOn
        }
    }
}
