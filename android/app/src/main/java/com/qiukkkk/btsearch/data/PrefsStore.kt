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

    private companion object {
        val KEY_PREFS = stringPreferencesKey("app_prefs_json")
        val KEY_FAVORITES = stringPreferencesKey("favorites_json")
        val KEY_HISTORY = stringPreferencesKey("history_json")
        val KEY_GRABBED = stringPreferencesKey("grabbed_json")
    }

    private val safeData: Flow<Preferences> = context.btSearchDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    val prefsFlow: Flow<AppPrefs> = safeData.map { prefs ->
        val raw = prefs[KEY_PREFS]
        if (raw.isNullOrBlank()) {
            AppPrefs()
        } else {
            runCatching { json.decodeFromString<AppPrefs>(raw) }.getOrDefault(AppPrefs())
        }
    }

    suspend fun savePrefs(prefs: AppPrefs) {
        context.btSearchDataStore.edit { store ->
            store[KEY_PREFS] = json.encodeToString(prefs)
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
}
