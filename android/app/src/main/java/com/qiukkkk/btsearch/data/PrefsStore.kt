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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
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

    private val _corruptWarningFlow = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val corruptWarningFlow: Flow<String> = _corruptWarningFlow.asSharedFlow()

    companion object {
        const val CURRENT_SOURCES_VERSION = 4

        private val KEY_PREFS = stringPreferencesKey("app_prefs_json")
        private val KEY_FAVORITES = stringPreferencesKey("favorites_json")
        private val KEY_HISTORY = stringPreferencesKey("history_json")
        private val KEY_GRABBED = stringPreferencesKey("grabbed_json")
        private val KEY_PINNED_HISTORY = stringPreferencesKey("pinned_history_json")
        private val KEY_FAVORITE_TAGS = stringPreferencesKey("favorite_tags_json")
        private val KEY_FAVORITES_BACKUP = stringPreferencesKey("favorites_json_corrupt_backup")
        private val KEY_HISTORY_BACKUP = stringPreferencesKey("history_json_corrupt_backup")
        private val KEY_GRABBED_BACKUP = stringPreferencesKey("grabbed_json_corrupt_backup")
        private val KEY_PINNED_HISTORY_BACKUP = stringPreferencesKey("pinned_history_json_corrupt_backup")
        private val KEY_FAVORITE_TAGS_BACKUP = stringPreferencesKey("favorite_tags_json_corrupt_backup")

        @Suppress("DEPRECATION")
        fun normalizePrefs(raw: AppPrefs): AppPrefs {
            var p = raw
            if (p.themeMode == ThemeMode.AMOLED) {
                p = p.copy(themeMode = ThemeMode.DARK, pureBlack = true)
            }
            if (p.sourcesDefaultsVersion < CURRENT_SOURCES_VERSION) {
                // 一次性把老版本默认源集合平滑升级为默认全开全部 22 个搜索源
                p = p.copy(
                    enabledSources = DEFAULT_ALL_SOURCE_IDS,
                    sourcesDefaultsVersion = CURRENT_SOURCES_VERSION,
                )
            }
            return p
        }
    }

    /**
     * 某条 JSON 解码失败时保留原始字符串到 *_corrupt_backup（只备份一次），
     * 避免 UI 显示空列表后下一次保存把用户原有收藏/历史永久覆盖。
     */
    private suspend fun backupCorruptOnce(backupKey: Preferences.Key<String>, label: String, raw: String) {
        var backedUp = false
        runCatching {
            context.btSearchDataStore.edit { store ->
                if (store[backupKey] == null) {
                    store[backupKey] = raw
                    backedUp = true
                }
            }
        }
        if (backedUp) {
            _corruptWarningFlow.tryEmit("检测到本地${label}数据损坏，已自动保留备份")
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
            try {
                json.decodeFromString<List<BtItem>>(raw)
            } catch (e: Exception) {
                backupCorruptOnce(KEY_FAVORITES_BACKUP, "收藏夹", raw)
                emptyList()
            }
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
            try {
                json.decodeFromString<List<String>>(raw)
            } catch (e: Exception) {
                backupCorruptOnce(KEY_HISTORY_BACKUP, "搜索历史", raw)
                emptyList()
            }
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
            try {
                json.decodeFromString<List<String>>(raw)
            } catch (e: Exception) {
                backupCorruptOnce(KEY_GRABBED_BACKUP, "已取用记录", raw)
                emptyList()
            }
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
            try {
                json.decodeFromString<List<String>>(raw)
            } catch (e: Exception) {
                backupCorruptOnce(KEY_PINNED_HISTORY_BACKUP, "置顶搜索", raw)
                emptyList()
            }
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
            try {
                json.decodeFromString<List<String>>(raw)
            } catch (e: Exception) {
                backupCorruptOnce(KEY_FAVORITE_TAGS_BACKUP, "收藏标签", raw)
                emptyList()
            }
        }
    }

    suspend fun saveFavoriteTags(list: List<String>) {
        context.btSearchDataStore.edit { store ->
            store[KEY_FAVORITE_TAGS] = json.encodeToString(list)
        }
    }
}
