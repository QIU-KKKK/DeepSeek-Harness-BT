package com.qiukkkk.btsearch.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.DEFAULT_ALL_SOURCE_IDS
import com.qiukkkk.btsearch.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.btSearchDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bt_search_prefs"
)

class PrefsStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    companion object {
        const val CURRENT_SOURCES_VERSION = 2

        private val KEY_PREFS = stringPreferencesKey("app_prefs_json")
        private val KEY_FAVORITES = stringPreferencesKey("favorites_json")
        private val KEY_HISTORY = stringPreferencesKey("history_json")
        private val KEY_GRABBED = stringPreferencesKey("grabbed_json")
        private val KEY_PINNED_HISTORY = stringPreferencesKey("pinned_history_json")
        private val KEY_FAVORITE_TAGS = stringPreferencesKey("favorite_tags_json")

        @Suppress("DEPRECATION")
        fun normalizePrefs(raw: AppPrefs): AppPrefs {
            var p = raw
            if (p.themeMode == ThemeMode.AMOLED) {
                p = p.copy(themeMode = ThemeMode.DARK, pureBlack = true)
            }
            if (p.sourcesDefaultsVersion < CURRENT_SOURCES_VERSION) {
                // 一次性把老版本默认 6 源平滑升级为默认全开全部 11 个搜索源
                p = p.copy(
                    enabledSources = DEFAULT_ALL_SOURCE_IDS,
                    sourcesDefaultsVersion = CURRENT_SOURCES_VERSION,
                )
            }
            return p
        }
    }

    private val safeData: Flow<Preferences> = context.btSearchDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    val prefsFlow: Flow<AppPrefs> = safeData.map { prefs ->
        val raw = prefs[KEY_PREFS]
        if (raw.isNullOrBlank()) {
            AppPrefs(sourcesDefaultsVersion = CURRENT_SOURCES_VERSION)
        } else {
            val decoded = runCatching { json.decodeFromString<AppPrefs>(raw) }
                .getOrDefault(AppPrefs(sourcesDefaultsVersion = CURRENT_SOURCES_VERSION))
            normalizePrefs(decoded)
        }
    }

    suspend fun savePrefs(prefs: AppPrefs) {
        val normalized = normalizePrefs(prefs.copy(sourcesDefaultsVersion = CURRENT_SOURCES_VERSION))
        context.btSearchDataStore.edit { store ->
            store[KEY_PREFS] = json.encodeToString(normalized)
        }
    }

    val favoritesFlow: Flow<List<BtItem>> = safeData.map { prefs ->
        val raw = prefs[KEY_FAVORITES]
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<BtItem>>(raw) }.getOrDefault(emptyList())
        }
    }

    suspend fun saveFavorites(list: List<BtItem>) {
        context.btSearchDataStore.edit { store ->
            store[KEY_FAVORITES] = json.encodeToString(list)
        }
    }

    val historyFlow: Flow<List<String>> = safeData.map { prefs ->
        val raw = prefs[KEY_HISTORY]
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
        }
    }

    suspend fun saveHistory(list: List<String>) {
        context.btSearchDataStore.edit { store ->
            store[KEY_HISTORY] = json.encodeToString(list)
        }
    }

    val grabbedFlow: Flow<List<String>> = safeData.map { prefs ->
        val raw = prefs[KEY_GRABBED]
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
        }
    }

    suspend fun saveGrabbed(list: List<String>) {
        context.btSearchDataStore.edit { store ->
            store[KEY_GRABBED] = json.encodeToString(list)
        }
    }

    val pinnedHistoryFlow: Flow<List<String>> = safeData.map { prefs ->
        val raw = prefs[KEY_PINNED_HISTORY]
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
        }
    }

    suspend fun savePinnedHistory(list: List<String>) {
        context.btSearchDataStore.edit { store ->
            store[KEY_PINNED_HISTORY] = json.encodeToString(list)
        }
    }

    val favoriteTagsFlow: Flow<List<String>> = safeData.map { prefs ->
        val raw = prefs[KEY_FAVORITE_TAGS]
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
        }
    }

    suspend fun saveFavoriteTags(list: List<String>) {
        context.btSearchDataStore.edit { store ->
            store[KEY_FAVORITE_TAGS] = json.encodeToString(list)
        }
    }
}
