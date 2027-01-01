package com.qiukkkk.btsearch.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.DEFAULT_CUSTOM_ACCENT
import com.qiukkkk.btsearch.model.MAX_THEME_COLORS
import com.qiukkkk.btsearch.model.normalizeThemeColor
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.LayoutPage
import com.qiukkkk.btsearch.model.ALL_SOURCE_IDS
import com.qiukkkk.btsearch.model.SavedFilter
import com.qiukkkk.btsearch.model.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.IOException

private val Context.btSearchDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bt_search_prefs"
)

/** 与 PrefsStore 共用的 Json 配置；internal 便于 JVM 单测用完全相同的解码口径覆盖坏数据检测。 */
internal val prefsJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    coerceInputValues = true
}

/** app_prefs_json 的纯解码结果（internal，便于 JVM 单测覆盖损坏检测与规范化）。 */
internal sealed interface PrefsDecode {
    data class Ok(val prefs: AppPrefs) : PrefsDecode
    data class Corrupt(val raw: String, val error: Throwable) : PrefsDecode
    /** 存储里没有该 key（首次启动或尚未写入）：不算损坏，可按默认值正常落盘。 */
    data class Missing(val prefs: AppPrefs) : PrefsDecode
}

/** 用与 PrefsStore 相同的 Json 配置解码 app_prefs_json，并做 normalizePrefs 规范化。 */
internal fun decodePrefsJson(raw: String?, json: Json = prefsJson): PrefsDecode {
    if (raw == null) {
        return PrefsDecode.Missing(AppPrefs(sourcesDefaultsVersion = PrefsStore.CURRENT_SOURCES_VERSION))
    }
    return try {
        // coerceInputValues 对旧版外观兼容有用，但不能将显式损坏的网络字段变成直连或全选。
        val saved = json.parseToJsonElement(raw) as? JsonObject ?: error("设置结构无效")
        for (key in listOf("proxyUrl", "clmMirrors")) {
            saved[key]?.let { require((it as? JsonPrimitive)?.isString == true) { "网络字段无效" } }
        }
        saved["enabledSources"]?.let { sources ->
            require(sources is JsonArray && sources.all {
                it is JsonPrimitive && it.isString && it.content.isNotBlank()
            }) { "来源列表无效" }
        }
        // 主题色是独立可选项。损坏的色值不能让整份网络设置失效。
        val clean = saved.toMutableMap()
        if ((saved["customAccentHex"] as? JsonPrimitive)?.isString != true) {
            clean.remove("customAccentHex")
            clean.remove("useCustomAccent")
        }
        for (key in listOf("panelGradientEnabled", "useCustomAccent")) {
            val field = saved[key] as? JsonPrimitive
            if (field == null || field.isString || field.content !in setOf("true", "false")) clean.remove(key)
        }
        val swatches = saved["savedThemeColors"] as? JsonArray
        if (swatches == null) clean.remove("savedThemeColors")
        else clean["savedThemeColors"] = JsonArray(swatches.filter { it is JsonPrimitive && it.isString })
        PrefsDecode.Ok(PrefsStore.normalizePrefs(json.decodeFromJsonElement<AppPrefs>(JsonObject(clean))))
    } catch (e: Exception) {
        PrefsDecode.Corrupt(raw, e)
    }
}

/**
 * 设置加载结果。
 * [healthy] = false 表示本次读取不可信（DataStore 读盘 IOException，或 app_prefs_json 解码失败）：
 * 调用方不得把内存里的默认值当作迁移结果写回覆盖磁盘上的原始数据。
 */
data class PrefsLoadResult(val prefs: AppPrefs, val healthy: Boolean)

/** 原始损坏文本仅供本机备份，不能进入 UiState、日志或普通收藏导出。 */
internal class FavoritesRead(
    val status: FavoritesReadStatus,
    val items: List<BtItem> = emptyList(),
    val invalidCount: Int = 0,
    val original: String? = null,
    val revision: Long = 0,
)

internal fun BtItem.hasFavoriteFields(): Boolean = id.isNotBlank() && title.isNotBlank() && source.isNotBlank()

internal fun decodeFavorites(raw: String?): FavoritesRead {
    if (raw == null) return FavoritesRead(FavoritesReadStatus.READY)
    val rows = try {
        prefsJson.decodeFromString<JsonArray>(raw)
    } catch (_: IllegalArgumentException) {
        return FavoritesRead(FavoritesReadStatus.CORRUPT, original = raw)
    }
    val valid = ArrayList<BtItem>(rows.size)
    for (row in rows) {
        if (row !is JsonObject) continue
        if (listOf("id", "title", "source").any { (row[it] as? JsonPrimitive)?.isString != true }) continue
        val item = try {
            prefsJson.decodeFromJsonElement<BtItem>(row)
        } catch (_: IllegalArgumentException) {
            continue
        }
        if (item.hasFavoriteFields()) valid.add(item)
    }
    if (valid.size == rows.size) return FavoritesRead(FavoritesReadStatus.READY, valid)
    val status = if (valid.isEmpty()) FavoritesReadStatus.CORRUPT else FavoritesReadStatus.PARTIAL
    return FavoritesRead(status, valid, rows.size - valid.size, raw)
}

/** 不经过 safeData 的 IOException → 空首选项兜底。备份失败也必须保留只读保护与手动另存入口。 */
internal suspend fun readFavoritesSafely(
    readRaw: suspend () -> String?,
    backupOnce: suspend (String) -> Unit,
): FavoritesRead {
    val loaded = try {
        decodeFavorites(readRaw())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return FavoritesRead(FavoritesReadStatus.READ_ERROR)
    }
    loaded.original?.let { raw ->
        try {
            backupOnce(raw)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 原键没有修改，手动另存仍可使用本次读取的完整原文。
        }
    }
    return loaded
}

/** 快照只引用不可变原件，版本阻挡相同数量替换和改动后又还原的过期清空。 */
internal data class FavoritesSnapshot(val items: List<BtItem>, val revision: Long)
internal data class FavoritesCommit(
    val snapshot: FavoritesSnapshot,
    val message: String,
    val changed: Boolean,
    val review: FavoriteImportPlan? = null,
)
internal enum class FavoriteAction { STAR, BATCH, IMPORT, UNSTAR, REMOVE_ORIGINAL, REMOVE_BATCH, CLEAR }

/** 只提交界面确认的新条目或待删除原件。保存失败的显式重试仍严格核对整个原件。 */
internal data class FavoritesEdit(
    val expected: FavoritesSnapshot,
    val action: FavoriteAction,
    val targets: List<BtItem> = emptyList(),
    val rejected: Int = 0,
    val duplicates: Int = 0,
    val strict: Boolean = false,
    val reviewed: FavoriteImportPreview? = null,
) {
    fun applyTo(latest: FavoritesSnapshot): FavoritesCommit? {
        if (strict && latest != expected) return null
        val rows = latest.items
        fun unchanged(message: String) = FavoritesCommit(latest, message, false)
        fun saved(next: List<BtItem>, message: String): FavoritesCommit {
            check(latest.revision < Long.MAX_VALUE)
            return FavoritesCommit(FavoritesSnapshot(next, latest.revision + 1), message, true)
        }

        when (action) {
            FavoriteAction.CLEAR -> {
                if (latest != expected || rows.isEmpty()) return unchanged("收藏已变化，已刷新，请重新确认清空")
                return saved(emptyList(), "已清空 ${rows.size} 条收藏")
            }
            FavoriteAction.UNSTAR, FavoriteAction.REMOVE_ORIGINAL, FavoriteAction.REMOVE_BATCH -> {
                // 规范键相同也可能对应更新后的记录。只删点中时的原件，旧藏里的重复项按次数扣减。
                val remaining = targets.groupingBy { it }.eachCount().toMutableMap()
                val conflicts = if (action == FavoriteAction.REMOVE_ORIGINAL) emptySet()
                    else HashAndFormat.conflictingHybrids(rows)
                val next = rows.filterNot { row ->
                    val count = remaining[row] ?: 0
                    if (count == 0 || row in conflicts) false else {
                        remaining[row] = count - 1
                        true
                    }
                }
                val removed = rows.size - next.size
                if (removed == 0) return unchanged("目标收藏已变化，已刷新列表")
                val suffix = if (removed < targets.size) "，其余记录已变化，已刷新" else ""
                val message = if (action == FavoriteAction.REMOVE_BATCH) "已移除 $removed 条收藏" else "已取消收藏"
                return saved(next, message + suffix)
            }
            else -> {
                // 其它窗口可能刚加入同一资源或互相矛盾的混合标识，必须在事务里再次校验。
                if (reviewed != null && latest != expected) return unchanged("收藏已变化，未导入，请重新选择备份文件")
                val conflicts = HashAndFormat.conflictingHybrids(rows + targets)
                val seen = rows.filterNot { it in conflicts }.mapTo(HashSet()) { it.canonicalKey() }
                val valid = targets.filterNot { it.identity.conflict || it in conflicts }
                val added = valid.filter { seen.add(it.canonicalKey()) }
                val invalid = rejected + targets.size - valid.size
                val skipped = duplicates + valid.size - added.size
                val warning = if (invalid == 0) "" else "，已跳过 $invalid 条资源标识冲突记录"
                if (action == FavoriteAction.IMPORT) {
                    val room = (FavoritesTransferPolicy.MAX_ITEMS - rows.size).coerceAtLeast(0)
                    // 文件读取后、提交前又有新收藏，以事务内的最新容量及标识冲突重新预览。
                    if (added.size > room || invalid > rejected) {
                        val take = added.take(room)
                        val preview = FavoriteImportPreview(take.size, skipped, 0, invalid, added.size - take.size)
                        return FavoritesCommit(
                            latest, preview.summary(), false,
                            if (take.isEmpty()) null else FavoriteImportPlan(latest, take, preview),
                        )
                    }
                }
                if (added.isEmpty()) return unchanged("未新增收藏，已刷新列表$warning")
                return when (action) {
                    FavoriteAction.IMPORT -> {
                        val summary = buildString {
                            append("已导入 ${added.size} 条收藏")
                            if (skipped > 0) append("，跳过 $skipped 条重复")
                            append(warning)
                            if (reviewed != null && reviewed.invalid > 0) append("，跳过 ${reviewed.invalid} 条坏行")
                            if (reviewed != null && reviewed.overflow > 0) append("，超出容量 ${reviewed.overflow} 条")
                        }
                        saved(rows + added, summary)
                    }
                    FavoriteAction.BATCH -> saved(added + rows, "已收藏 ${added.size} 条$warning")
                    else -> saved(added + rows, "已加入收藏")
                }
            }
        }
    }
}

internal data class FavoriteTagsSnapshot(
    val tags: List<String> = emptyList(),
    val revision: Long = 0,
    // 旧标签没有插入版本，统一视作 0；删除后再建的同名标签属于新记录。
    val addedAt: Map<String, Long> = emptyMap(),
)
internal data class FavoriteTagChange(val tag: String, val remove: Boolean, val addedAt: Long = 0)
internal data class FavoriteTagCommit(val snapshot: FavoriteTagsSnapshot, val message: String)

private const val MAX_FAVORITE_TAGS = 30

internal data class SavedFiltersRead(val items: List<SavedFilter>, val corrupt: Boolean = false)

/** 逐条严格解码，保留仍可用的方案。与 AppPrefs 分键，避免一条异常导致所有设置回退。 */
internal fun decodeSavedFilters(raw: String?): SavedFiltersRead {
    if (raw == null) return SavedFiltersRead(emptyList())
    // 上限 8×256 个字符，即便所有字符都按 JSON 转义也不需要超过 32 KiB。
    if (raw.length > 32_768) return SavedFiltersRead(emptyList(), corrupt = true)
    val rows = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
        ?: return SavedFiltersRead(emptyList(), corrupt = true)
    val valid = mutableListOf<SavedFilter>()
    for (row in rows) {
        if (valid.size == SavedFilter.LIMIT) break
        val entry = runCatching { Json.decodeFromJsonElement<SavedFilter>(row) }.getOrNull() ?: continue
        if (entry.saveDisabledReason(valid) == null) valid.add(entry)
    }
    return SavedFiltersRead(valid, corrupt = rows.size != valid.size)
}

internal data class SavedFilterEdit(val items: List<SavedFilter>, val warning: String? = null)

/** 一次只改一个方案，不按界面中的旧下标覆盖整份列表。 */
internal fun editSavedFilters(
    current: List<SavedFilter>,
    item: SavedFilter,
    remove: Boolean,
): SavedFilterEdit {
    if (remove) {
        return if (item in current) SavedFilterEdit(current - item)
        else SavedFilterEdit(current, "该方案已变动，请重新选择")
    }
    val warning = item.saveDisabledReason(current)
    return if (warning != null) SavedFilterEdit(current, warning)
    else SavedFilterEdit(listOf(item) + current)
}

/** 最近搜索与置顶关键词在同一事务内读取。版本仅用于拒绝过期的清空确认。 */
internal data class HistorySnapshot(
    val recent: List<String> = emptyList(),
    val pinned: List<String> = emptyList(),
    val revision: Long = 0,
) {
    val clearCount: Int get() = recent.count { it !in pinned }
    val visible: List<String> get() = (pinned + recent).distinct().take(16)
}

internal sealed interface HistoryChange {
    class Add(val keyword: String) : HistoryChange
    class Remove(val keyword: String) : HistoryChange
    class Pin(val keyword: String, val enabled: Boolean) : HistoryChange
    class Clear(val confirmed: HistorySnapshot) : HistoryChange
}

internal data class HistoryCommit(val snapshot: HistorySnapshot, val message: String? = null)

private fun decodeHistory(raw: String?): List<String>? {
    if (raw == null) return emptyList()
    return try {
        prefsJson.decodeFromString<List<String>>(raw).takeIf { list -> list.none { it.isBlank() } }
    } catch (_: IllegalArgumentException) {
        null
    }
}

private const val MAX_HISTORY = 30
private const val MAX_PINNED_HISTORY = 20

private fun changeHistory(current: HistorySnapshot, change: HistoryChange): HistoryCommit {
    val recent = current.recent
    val pinned = current.pinned
    fun unchanged(message: String? = null) = HistoryCommit(current, message)
    val missing = "这条记录已不存在，已刷新最近搜索"
    val result = when (change) {
        is HistoryChange.Add -> {
            val kw = change.keyword
            if (kw.isBlank()) return unchanged()
            HistoryCommit(current.copy(recent = (listOf(kw) + recent.filterNot { it == kw }).take(MAX_HISTORY)))
        }
        is HistoryChange.Remove -> {
            val kw = change.keyword
            if (kw in pinned) return unchanged("这条记录已置顶，请先取消置顶")
            if (kw !in recent) return unchanged(missing)
            HistoryCommit(current.copy(recent = recent.filterNot { it == kw }))
        }
        is HistoryChange.Pin -> {
            val kw = change.keyword
            if (change.enabled == (kw in pinned)) return unchanged("置顶状态已变化，已刷新最近搜索")
            if (change.enabled && kw !in recent) return unchanged(missing)
            val next = if (change.enabled) (listOf(kw) + pinned).take(MAX_PINNED_HISTORY) else pinned.filterNot { it == kw }
            HistoryCommit(current.copy(pinned = next), if (change.enabled) "已置顶搜索" else "已取消置顶")
        }
        is HistoryChange.Clear -> {
            if (change.confirmed != current) return unchanged("最近搜索已变化，未清空，请重新确认")
            if (current.clearCount == 0) return unchanged("没有可清空的最近搜索")
            HistoryCommit(current.copy(recent = recent.filter { it in pinned }), "已清空 ${current.clearCount} 条最近搜索")
        }
    }
    if (result.snapshot == current) return unchanged()
    return result.copy(snapshot = result.snapshot.copy(revision = Math.addExact(current.revision, 1L)))
}

class PrefsStore(private val context: Context) {

    private val json = prefsJson

    private val _corruptWarningFlow = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val corruptWarningFlow: Flow<String> = _corruptWarningFlow.asSharedFlow()

    companion object {
        const val CURRENT_SOURCES_VERSION = 4

        private val KEY_PREFS = stringPreferencesKey("app_prefs_json")
        private val KEY_PREFS_BACKUP = stringPreferencesKey("app_prefs_json_corrupt_backup")
        private val KEY_FAVORITES = stringPreferencesKey("favorites_json")
        private val KEY_FAVORITES_REVISION = longPreferencesKey("favorites_revision_v1")
        private val KEY_HISTORY = stringPreferencesKey("history_json")
        private val KEY_HISTORY_REVISION = longPreferencesKey("history_revision_v1")
        private val KEY_GRABBED = stringPreferencesKey("grabbed_json")
        private val KEY_PINNED_HISTORY = stringPreferencesKey("pinned_history_json")
        private val KEY_FAVORITE_TAGS = stringPreferencesKey("favorite_tags_json")
        private val KEY_TAGS_REVISION = longPreferencesKey("favorite_tags_revision_v1")
        private val KEY_TAGS_ADDED_AT = stringPreferencesKey("favorite_tags_added_at_v1")
        private val KEY_SAVED_FILTERS = stringPreferencesKey("saved_filters_v1")
        private val KEY_SAVED_FILTERS_BACKUP = stringPreferencesKey("saved_filters_v1_corrupt_backup")
        private val KEY_FAVORITES_BACKUP = stringPreferencesKey("favorites_json_corrupt_backup")
        private val KEY_HISTORY_BACKUP = stringPreferencesKey("history_json_corrupt_backup")
        private val KEY_GRABBED_BACKUP = stringPreferencesKey("grabbed_json_corrupt_backup")
        private val KEY_PINNED_HISTORY_BACKUP = stringPreferencesKey("pinned_history_json_corrupt_backup")
        private val KEY_FAVORITE_TAGS_BACKUP = stringPreferencesKey("favorite_tags_json_corrupt_backup")

        /** 事务内只处理本次意图，不使用窗口之前读出的整张列表覆盖其它窗口。 */
        internal suspend fun commitHistory(
            data: DataStore<Preferences>,
            change: HistoryChange,
        ): HistoryCommit {
            lateinit var result: HistoryCommit
            data.edit { values ->
                val before = HistorySnapshot(
                    recent = checkNotNull(decodeHistory(values[KEY_HISTORY])) { "最近搜索无法读取" },
                    pinned = checkNotNull(decodeHistory(values[KEY_PINNED_HISTORY])) { "置顶搜索无法读取" },
                    revision = values[KEY_HISTORY_REVISION] ?: 0L,
                )
                result = changeHistory(before, change)
                val after = result.snapshot
                if (after.recent != before.recent) values[KEY_HISTORY] = prefsJson.encodeToString(after.recent)
                if (after.pinned != before.pinned) values[KEY_PINNED_HISTORY] = prefsJson.encodeToString(after.pinned)
                if (after.revision != before.revision) values[KEY_HISTORY_REVISION] = after.revision
            }
            return result
        }

        /** DataStore 串行事务中复读原件，损坏时不覆盖任何一行。 */
        internal suspend fun commitFavorites(
            data: DataStore<Preferences>,
            edit: FavoritesEdit,
        ): FavoritesCommit? = withContext(Dispatchers.IO) {
            var result: FavoritesCommit? = null
            data.edit { values ->
                val current = decodeFavorites(values[KEY_FAVORITES])
                if (current.status != FavoritesReadStatus.READY) return@edit
                val before = FavoritesSnapshot(current.items, values[KEY_FAVORITES_REVISION] ?: 0)
                val applied = edit.applyTo(before) ?: return@edit
                if (applied.changed) {
                    values[KEY_FAVORITES] = prefsJson.encodeToString(applied.snapshot.items)
                    values[KEY_FAVORITES_REVISION] = applied.snapshot.revision
                }
                result = applied
            }
            result
        }

        private fun readTags(values: Preferences): FavoriteTagsSnapshot? {
            val tags = decodeHistory(values[KEY_FAVORITE_TAGS]) ?: return null
            val revision = values[KEY_TAGS_REVISION] ?: 0L
            val addedAt = try {
                values[KEY_TAGS_ADDED_AT]?.let { prefsJson.decodeFromString<Map<String, Long>>(it) }.orEmpty()
            } catch (_: IllegalArgumentException) {
                return null
            }
            if (addedAt.values.any { it !in 0L..revision }) return null
            return FavoriteTagsSnapshot(tags, revision, addedAt)
        }

        internal suspend fun commitFavoriteTag(
            data: DataStore<Preferences>,
            change: FavoriteTagChange,
        ): FavoriteTagCommit {
            lateinit var result: FavoriteTagCommit
            data.edit { values ->
                val current = checkNotNull(readTags(values)) { "收藏标签无法读取" }
                val tag = change.tag.trim()
                require(tag.isNotEmpty())
                val tags = current.tags
                if (change.remove && (tag !in tags || (current.addedAt[tag] ?: 0L) != change.addedAt)) {
                    result = FavoriteTagCommit(current, "目标标签已变化，已刷新列表")
                    return@edit
                }
                if (!change.remove && tags.any { it.equals(tag, ignoreCase = true) }) {
                    result = FavoriteTagCommit(current, "标签已收藏，已刷新列表")
                    return@edit
                }
                check(current.revision < Long.MAX_VALUE)
                val revision = current.revision + 1
                val next = if (change.remove) tags - tag else (listOf(tag) + tags).take(MAX_FAVORITE_TAGS)
                val addedAt = current.addedAt.filterKeys { it in next }.toMutableMap()
                if (!change.remove) addedAt[tag] = revision
                values[KEY_FAVORITE_TAGS] = prefsJson.encodeToString(next)
                values[KEY_TAGS_REVISION] = revision
                values[KEY_TAGS_ADDED_AT] = prefsJson.encodeToString(addedAt)
                result = FavoriteTagCommit(
                    FavoriteTagsSnapshot(next, revision, addedAt),
                    if (change.remove) "已移除标签" else "已收藏标签：$tag",
                )
            }
            return result
        }

        @Suppress("DEPRECATION")
        fun normalizePrefs(raw: AppPrefs): AppPrefs {
            val customHex = normalizeThemeColor(raw.customAccentHex)
            var p = raw.copy(
                customAccentHex = customHex ?: DEFAULT_CUSTOM_ACCENT,
                useCustomAccent = raw.useCustomAccent && customHex != null,
                savedThemeColors = raw.savedThemeColors.asSequence().mapNotNull(::normalizeThemeColor)
                    .distinct().take(MAX_THEME_COLORS).toList(),
                glassFrostPercent = raw.glassFrostPercent.coerceIn(1, 100),
                searchGridColumns = LayoutPage.SEARCH.preferredColumns(raw),
                favoritesGridColumns = LayoutPage.FAVORITES.preferredColumns(raw),
            )
            if (p.themeMode == ThemeMode.AMOLED) {
                p = p.copy(themeMode = ThemeMode.DARK, pureBlack = true)
            }
            // 迁移只剔除已下线的来源。空选择保留为空，由用户主动重新选择。
            p = p.copy(
                enabledSources = p.enabledSources.filterTo(LinkedHashSet()) { it in ALL_SOURCE_IDS },
                sourcesDefaultsVersion = maxOf(p.sourcesDefaultsVersion, CURRENT_SOURCES_VERSION),
            )
            // 未知/非法 favSort 规范化为 "recent"；旧 JSON 缺失该字段时反序列化默认值即 "recent"。
            p = p.copy(favSort = normalizeFavSort(p.favSort))
            return p
        }

        /**
         * 收藏排序规范化：接受 recent / title / size / seeders（忽略大小写与首尾空白）及旧枚举名
         * （title_asc / size_desc / seeders_desc），其余未知值一律回退 "recent"。
         * 解析规则与 ui.screens.FavoriteSort.fromPref 保持一致（单测交叉校验）。
         */
        internal fun normalizeFavSort(raw: String?): String {
            val value = raw?.trim()?.lowercase().orEmpty()
            return when (value) {
                "recent" -> "recent"
                "title", "title_asc" -> "title"
                "size", "size_desc" -> "size"
                "seeders", "seeders_desc" -> "seeders"
                else -> "recent"
            }
        }
    }

    /**
     * 某条 JSON 解码失败时保留原始字符串到 *_corrupt_backup（只备份一次），
     * 避免 UI 显示空列表后下一次保存把用户原有收藏/历史永久覆盖。
     */
    private suspend fun backupCorruptOnce(backupKey: Preferences.Key<String>, label: String, raw: String) {
        var backedUp = false
        try {
            context.btSearchDataStore.edit { store ->
                if (store[backupKey] == null) {
                    store[backupKey] = raw
                    backedUp = true
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return
        }
        if (backedUp) {
            _corruptWarningFlow.tryEmit("检测到本地${label}数据损坏，已自动保留备份")
        }
    }

    private val safeData: Flow<Preferences> = context.btSearchDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    /**
     * 读取设置并携带健康标志：
     * - app_prefs_json 解码失败：先把原始 JSON 字符串原样备份到 app_prefs_json_corrupt_backup（只备份一次）
     *   并触发 corruptWarningFlow 提示（含 favSort 在内的全部原始设置都保留在备份里）；
     * - DataStore 读盘 IOException：同样标记 healthy = false（没有可备份的原始串，但不允许默认值回写覆盖）。
     */
    val prefsLoadFlow: Flow<PrefsLoadResult> = context.btSearchDataStore.data
        .map { prefs ->
            val raw = prefs[KEY_PREFS]
            when (val decoded = decodePrefsJson(raw, json)) {
                is PrefsDecode.Ok -> PrefsLoadResult(decoded.prefs, healthy = true)
                is PrefsDecode.Missing -> PrefsLoadResult(decoded.prefs, healthy = true)
                is PrefsDecode.Corrupt -> {
                    backupCorruptOnce(KEY_PREFS_BACKUP, "设置", decoded.raw)
                    PrefsLoadResult(
                        AppPrefs(sourcesDefaultsVersion = CURRENT_SOURCES_VERSION),
                        healthy = false,
                    )
                }
            }
        }
        .catch { e ->
            if (e is IOException) {
                emit(PrefsLoadResult(AppPrefs(sourcesDefaultsVersion = CURRENT_SOURCES_VERSION), healthy = false))
            } else {
                throw e
            }
        }

    /** 兼容旧调用：只取配置值；迁移写回必须使用 [prefsLoadFlow] 并检查 healthy。 */
    val prefsFlow: Flow<AppPrefs> = prefsLoadFlow.map { it.prefs }

    suspend fun savePrefs(prefs: AppPrefs) {
        require(BtRepository.isValidProxy(prefs.proxyUrl)) { "代理设置无效，未保存" }
        val normalized = normalizePrefs(prefs.copy(sourcesDefaultsVersion = CURRENT_SOURCES_VERSION))
        context.btSearchDataStore.edit { store ->
            store[KEY_PREFS] = json.encodeToString(normalized)
        }
    }

    internal suspend fun readFavorites(): FavoritesRead = withContext(Dispatchers.IO) {
        var revision = 0L
        val read = readFavoritesSafely(
            readRaw = {
                val values = context.btSearchDataStore.data.first()
                revision = values[KEY_FAVORITES_REVISION] ?: 0L
                values[KEY_FAVORITES]
            },
            backupOnce = { backupCorruptOnce(KEY_FAVORITES_BACKUP, "收藏夹", it) },
        )
        FavoritesRead(read.status, read.items, read.invalidCount, read.original, revision)
    }

    internal suspend fun saveFavorites(edit: FavoritesEdit): FavoritesCommit? =
        commitFavorites(context.btSearchDataStore, edit)

    /** 仅收藏内容或版本改变才重新解析。发现坏原件，交还现有的重新读取和备份流程。 */
    internal val favoritesFlow: Flow<FavoritesSnapshot?> = context.btSearchDataStore.data
        .map { it[KEY_FAVORITES] to (it[KEY_FAVORITES_REVISION] ?: 0L) }
        .distinctUntilChanged()
        .map { (raw, revision) ->
            val read = decodeFavorites(raw)
            if (read.status == FavoritesReadStatus.READY) FavoritesSnapshot(read.items, revision) else null
        }
        .flowOn(Dispatchers.IO)
        .catch { failure ->
            if (failure is CancellationException) throw failure
            emit(null)
        }

    internal val historyFlow: Flow<HistorySnapshot?> = context.btSearchDataStore.data
        .map { values ->
            val rawRecent = values[KEY_HISTORY]
            val rawPinned = values[KEY_PINNED_HISTORY]
            val recent = decodeHistory(rawRecent)
            val pinned = decodeHistory(rawPinned)
            if (recent == null && rawRecent != null) backupCorruptOnce(KEY_HISTORY_BACKUP, "搜索历史", rawRecent)
            if (pinned == null && rawPinned != null) backupCorruptOnce(KEY_PINNED_HISTORY_BACKUP, "置顶搜索", rawPinned)
            if (recent == null || pinned == null) null
            else HistorySnapshot(recent, pinned, values[KEY_HISTORY_REVISION] ?: 0L)
        }
        .distinctUntilChanged()
        .catch { error ->
            if (error is CancellationException) throw error
            emit(null)
        }

    internal suspend fun editHistory(change: HistoryChange): HistoryCommit = commitHistory(context.btSearchDataStore, change)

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

    internal val favoriteTagsFlow: Flow<FavoriteTagsSnapshot?> = context.btSearchDataStore.data
        .map { prefs ->
            val snapshot = readTags(prefs)
            val raw = prefs[KEY_FAVORITE_TAGS]
            if (snapshot == null && raw != null) backupCorruptOnce(KEY_FAVORITE_TAGS_BACKUP, "收藏标签", raw)
            snapshot
        }
        .distinctUntilChanged()
        .catch { failure ->
            if (failure is CancellationException) throw failure
            emit(null)
        }

    internal suspend fun editFavoriteTag(change: FavoriteTagChange): FavoriteTagCommit =
        commitFavoriteTag(context.btSearchDataStore, change)

    internal val savedFiltersFlow: Flow<List<SavedFilter>> = context.btSearchDataStore.data.map { prefs ->
        val raw = prefs[KEY_SAVED_FILTERS]
        val decoded = decodeSavedFilters(raw)
        if (decoded.corrupt && raw != null) {
            backupCorruptOnce(KEY_SAVED_FILTERS_BACKUP, "常用筛选", raw)
        }
        decoded.items
    }

    internal suspend fun updateSavedFilters(item: SavedFilter, remove: Boolean): SavedFilterEdit {
        lateinit var result: SavedFilterEdit
        context.btSearchDataStore.edit { prefs ->
            val raw = prefs[KEY_SAVED_FILTERS]
            val decoded = decodeSavedFilters(raw)
            result = editSavedFilters(decoded.items, item, remove)
            if (result.warning == null) {
                if (decoded.corrupt && raw != null && prefs[KEY_SAVED_FILTERS_BACKUP] == null) {
                    prefs[KEY_SAVED_FILTERS_BACKUP] = raw
                }
                prefs[KEY_SAVED_FILTERS] = Json.encodeToString(result.items)
            }
        }
        return result
    }
}
