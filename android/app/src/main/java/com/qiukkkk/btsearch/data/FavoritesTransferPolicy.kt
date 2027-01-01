package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.FavoritesBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.Instant

/** 启动流程完成不保证收藏读成功。只有 READY 的列表（包括真空库）能用作写入基线。 */
enum class FavoritesReadStatus {
    LOADING, READY, READ_ERROR, CORRUPT, PARTIAL, CHANGED;

    val damaged: Boolean get() = this == CORRUPT || this == PARTIAL
    val canRetry: Boolean get() = this == READ_ERROR || this == CHANGED || damaged
}

// 进程共享，不能随 Activity 重建或用户重复点击绕开。等待在调度 IO 之前挂起，不占工作线程。
private const val FILE_READ_LIMIT = 2
private val fileReadSlots = Semaphore(FILE_READ_LIMIT)
private val fileCloseSlots = Semaphore(FILE_READ_LIMIT)

internal enum class FavoriteFileStage { WAIT, READ, VERIFY, ENCODE, WRITE }

internal class FavoriteFileStatus(
    val id: Long,
    val stage: FavoriteFileStage,
    val error: String? = null,
) {
    val canCancel: Boolean get() = stage != FavoriteFileStage.WRITE && error == null
    val importing: Boolean get() = stage == FavoriteFileStage.WAIT || stage == FavoriteFileStage.READ || stage == FavoriteFileStage.VERIFY
}

/**
 * 由 Activity 在主线程拥有。只在后台打开/读写文件和编码，回到主线程才能交给收藏事务。
 * 不把 Uri、原件和失败时的重试闭包放进可保存状态。每次重试都产生独立代次。
 */
internal class FavoriteFileTransfers(
    private val scope: CoroutineScope,
    private val notify: (String) -> Unit,
) {
    private val status = MutableStateFlow<FavoriteFileStatus?>(null)
    val state = status.asStateFlow()
    private var generation = 0L
    private var running: Job? = null
    private var retry: (() -> Unit)? = null

    private fun start(
        stage: FavoriteFileStage,
        failure: String,
        again: () -> Unit,
        work: suspend () -> Unit,
    ): Job? {
        if (!scope.isActive || status.value != null) return null
        val id = ++generation
        status.value = FavoriteFileStatus(id, stage)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: BackupProblem) {
                if (isActive && generation == id) notify(problem.notice)
            } catch (_: Exception) {
                if (isActive && generation == id) {
                    retry = again
                    status.value = FavoriteFileStatus(id, stage, failure)
                }
            } finally {
                if (generation == id) {
                    running = null
                    if (retry == null) status.value = null
                }
            }
        }
        running = job
        job.start()
        return job
    }

    fun importFile(
        failure: String,
        read: suspend () -> String,
        deliver: suspend (String) -> Unit,
    ): Job? = start(FavoriteFileStage.READ, failure, { importFile(failure, read, deliver) }) {
        // 打开、读取和 use 关闭都在许可内。点击取消立即结束界面等待，底层调用真正退出才释放。
        if (fileReadSlots.availablePermits == 0) status.value = FavoriteFileStatus(generation, FavoriteFileStage.WAIT)
        val json = fileReadSlots.withPermit {
            currentCoroutineContext().ensureActive()
            status.value = FavoriteFileStatus(generation, FavoriteFileStage.READ)
            withContext(Dispatchers.IO) { read() }
        }
        currentCoroutineContext().ensureActive()
        status.value = FavoriteFileStatus(generation, FavoriteFileStage.VERIFY)
        deliver(json)
    }

    fun prepareExport(encode: () -> String?, chooseDestination: (String) -> Unit): Job? =
        start(FavoriteFileStage.ENCODE, "无法生成收藏备份，请稍后重试。", { prepareExport(encode, chooseDestination) }) {
            val json = withContext(Dispatchers.Default) { encode() }
            currentCoroutineContext().ensureActive()
            if (json.isNullOrBlank()) notify(FavoritesTransferPolicy.LOADING_MESSAGE) else chooseDestination(json)
        }

    /** 目标文件一旦开始写入，不能把关闭界面当作撤销。失败后只允许用原快照另存。 */
    fun writeExport(failure: String, success: String, chooseAgain: () -> Unit, write: () -> Unit): Job? =
        start(FavoriteFileStage.WRITE, failure, chooseAgain) {
            withContext(Dispatchers.IO) { write() }
            currentCoroutineContext().ensureActive()
            notify(success)
        }

    /** 先撤下界面和失效旧回调，再取消后台作业。慢提供器即使不理会 close 也不能阻塞主线程。 */
    fun cancel(displayed: FavoriteFileStatus) {
        val active = status.value ?: return
        if (active.id != displayed.id || !active.canCancel) return
        val old = running
        ++generation
        running = null
        status.value = null
        notify(if (active.importing) "已取消导入，未修改收藏" else "已取消备份")
        old?.cancel()
    }

    fun finishFailure(displayed: FavoriteFileStatus, retryNow: Boolean) {
        if (displayed !== status.value || displayed.error == null) return
        val action = retry ?: return
        ++generation
        retry = null
        status.value = null
        if (retryNow) action()
    }
}

internal class BackupProblem(val notice: String) : IllegalArgumentException(notice)

internal class FavoriteImportRows(val items: List<BtItem>, val invalid: Int = 0)

/** 只把统计交给界面。每个实例对应一次独立确认，不能用上一次弹窗提交新文件。 */
class FavoriteImportPreview internal constructor(
    val count: Int,
    val duplicates: Int,
    val invalid: Int,
    val conflicts: Int,
    val overflow: Int,
) {
    val needsConfirmation: Boolean get() = invalid + conflicts + overflow > 0

    fun summary(): String = buildString {
        append("可导入 $count 条，重复 $duplicates 条，坏行 ${invalid + conflicts} 条")
        if (conflicts > 0) append("（其中资源标识冲突 $conflicts 条）")
        append("，超出容量 $overflow 条。常规导入上限为 ${FavoritesTransferPolicy.MAX_ITEMS} 条，不会替换已有收藏。")
    }
}

internal class FavoriteImportPlan(
    val original: FavoritesSnapshot,
    val items: List<BtItem>,
    val preview: FavoriteImportPreview,
)

/**
 * 阶段 19：收藏备份/导入的首读门禁与 SAF 快照策略（纯 Kotlin，无 Android 依赖）。
 *
 * 背景：MainViewModel 的收藏首次磁盘读取在协程中完成，完成前 UiState.favorites 只是初始空列表。
 * 若在首读完成前导出，会写出「空备份」覆盖已有备份；若此时导入，会把空列表当作合并基线，
 * 只保留新导入项而丢掉本机已有收藏。读取失败或部分损坏时也不能将临时列表当作原件。
 */
object FavoritesTransferPolicy {
    internal const val MAX_BYTES = 16 * 1024 * 1024
    internal const val MAX_ITEMS = 500
    private const val TOO_LARGE = "收藏备份超过 16 MiB，未写入"
    private val backupJson = Json { encodeDefaults = true; prettyPrint = true }

    /** 使用真实字节数。长度未知或声明错误的提供器最多只读到上限后的第一个字节。 */
    internal suspend fun readBackup(input: InputStream): String {
        val context = currentCoroutineContext()
        context.ensureActive()
        val outcome = suspendCancellableCoroutine<Result<String>> { result ->
            result.invokeOnCancellation {
                // close 也可能永久阻塞，额外关闭任务同样有上限，满额时不再排队。
                // 正常退出仍由调用端 use 关闭，读取许可一直持有到该路径结束。
                if (fileCloseSlots.tryAcquire()) {
                    Dispatchers.IO.dispatch(EmptyCoroutineContext) {
                        try {
                            runCatching { input.close() }
                        } finally {
                            fileCloseSlots.release()
                        }
                    }
                }
            }
            // 失败通过值返回，恢复协程后原样抛出。避免恢复堆栈时复制提供器的权限或 I/O 异常。
            val readResult = runCatching {
                val output = BackupBuffer()
                val buffer = ByteArray(8192)
                while (true) {
                    context.ensureActive()
                    val read = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES + 1 - output.size()))
                    if (read < 0) break
                    if (read == 0) {
                        val byte = input.read()
                        if (byte < 0) break
                        output.write(byte)
                    } else output.write(buffer, 0, read)
                }
                context.ensureActive()
                output.decode()
            }
            result.resumeWith(Result.success(readResult))
        }
        return outcome.getOrThrow()
    }

    private class BackupBuffer : ByteArrayOutputStream(8192) {
        override fun write(b: Int) {
            if (count >= MAX_BYTES) throw BackupProblem(TOO_LARGE)
            super.write(b)
        }
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len > MAX_BYTES - count) throw BackupProblem(TOO_LARGE)
            super.write(b, off, len)
        }
        fun decode(): String = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(buf, 0, count)).toString()
        } catch (_: CharacterCodingException) {
            throw BackupProblem("备份文件不是有效的 UTF-8 文本")
        }
    }

    /** 保持 Android 版本 1 包装和原件。流式编码超过上限即停止，不创建目标文件。 */
    @OptIn(ExperimentalSerializationApi::class)
    internal fun encodeBackup(rows: List<BtItem>, exportedAt: String = Instant.now().toString()): String {
        val buffer = BackupBuffer()
        val backup = FavoritesBackup(version = 1, exportedAt = exportedAt, favorites = rows)
        backupJson.encodeToStream(backup, buffer)
        return buffer.decode()
    }

    internal fun decodeBackup(raw: String): FavoriteImportRows {
        if (raw.length > MAX_BYTES) throw BackupProblem(TOO_LARGE)
        if (raw.length > MAX_BYTES / 3) {
            // 也保护直接传入字符串的调用，不为逼近上限的文本再复制一整份 UTF-8 字节数组。
            var bytes = 0
            var index = 0
            while (index < raw.length) {
                val cp = raw.codePointAt(index)
                bytes += when {
                    cp < 0x80 -> 1
                    cp < 0x800 -> 2
                    cp < 0x10000 -> 3
                    else -> 4
                }
                if (bytes > MAX_BYTES) throw BackupProblem(TOO_LARGE)
                index += Character.charCount(cp)
            }
        }
        val text = raw.removePrefix("\uFEFF")
        if (text.isBlank()) throw BackupProblem("所选文件为空")
        val root = try {
            Json.parseToJsonElement(text)
        } catch (_: IllegalArgumentException) {
            throw BackupProblem("JSON 格式无效")
        }
        val rows = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                val version = root["version"]
                if (version != null && (version !is JsonPrimitive || version.isString || version.content != "1")) {
                    throw BackupProblem("不支持此收藏备份版本")
                }
                root["favorites"] as? JsonArray
            }
            else -> null
        } ?: throw BackupProblem("未找到有效的收藏数组")
        val items = rows.mapNotNull { row ->
            if (row !is JsonObject) null else try {
                migrate(row)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        return FavoriteImportRows(items, rows.size - items.size)
    }

    /** 只迁移用户选中的备份。DataStore 的原件首读仍按严格规则核对，不会自动修复或覆盖坏库。 */
    private fun migrate(row: JsonObject): BtItem {
        fun field(name: String, numeric: Boolean = false): String? {
            val value = row[name]?.takeUnless { it is JsonNull } ?: return null
            require(value is JsonPrimitive)
            if (!value.isString) {
                val number = value.content.toDoubleOrNull()
                require(numeric && number != null && number.isFinite())
                if (name == "id" && number % 1.0 == 0.0 && kotlin.math.abs(number) <= 9_007_199_254_740_991.0) {
                    return number.toLong().toString()
                }
            }
            return value.content
        }
        fun names(name: String): List<String> {
            val value = row[name]?.takeUnless { it is JsonNull } ?: return emptyList()
            require(value is JsonArray)
            return value.map { require(it is JsonPrimitive && it.isString); it.content }
        }
        fun web(name: String): String? {
            val value = field(name)?.trim()?.takeIf(String::isNotEmpty) ?: return null
            val uri = URI.create(value)
            require((uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.rawAuthority.isNullOrBlank())
            return value
        }
        val title = field("title")?.takeIf(String::isNotBlank) ?: throw IllegalArgumentException()
        val source = field("source")?.takeIf(String::isNotBlank) ?: "legacy"
        val href = web("href")
        val id = field("id", numeric = true)?.takeIf(String::isNotBlank) ?: href ?: title
        val hashes = listOf("infoHash", "hash", "info_hash", "infohash")
            .mapNotNull { HashAndFormat.normalizeInfoHash(field(it)) }.distinct()
        val magnet = field("magnet")?.trim()?.takeIf(String::isNotBlank)
        if (magnet != null) require(magnet.startsWith("magnet:?", ignoreCase = true))
        val size = field("size", numeric = true)
        val item = BtItem(
            id = id, title = title, source = source, provider = field("provider").orEmpty(),
            sources = names("sources"), providers = names("providers"), type = field("type") ?: "其他",
            size = size?.trim()?.toLongOrNull()?.takeIf { it >= 0 } ?: HashAndFormat.parseSize(size),
            createdAt = field("createdAt", numeric = true), magnet = magnet, torrent = web("torrent"),
            href = href, publisher = field("publisher").orEmpty(), format = field("format"),
            seeders = HashAndFormat.parsePeerText(field("seeders", numeric = true)),
            leechers = HashAndFormat.parsePeerText(field("leechers", numeric = true)),
            fileCount = field("fileCount", numeric = true)?.trim()?.toIntOrNull()?.takeIf { it >= 0 },
            infoHash = hashes.firstOrNull(), isolated = hashes.size > 1,
        )
        if (magnet != null) {
            require(item.identity.conflict || item.identity.hash != null || item.identity.v2 != null)
        }
        return item
    }

    internal fun plan(
        decoded: FavoriteImportRows,
        current: FavoritesSnapshot,
        opened: FavoritesSnapshot = current,
        reading: FavoritesSnapshot = opened,
        importing: Boolean = true,
    ): FavoriteImportPlan {
        val items = decoded.items
        val conflicts = HashAndFormat.conflictingHybrids(current.items + items)
        val seen = current.items.filterNot { it in conflicts }.mapTo(HashSet()) { it.canonicalKey() }
        // 选择器打开到读完之间，两个时刻可见的原件都不能被旧备份复活。
        fun rememberExisting(snapshot: FavoritesSnapshot) {
            if (snapshot == current) return
            val prior = HashAndFormat.conflictingHybrids(snapshot.items)
            snapshot.items.filterNot { it in prior }.mapTo(seen) { it.canonicalKey() }
        }
        if (importing) {
            rememberExisting(opened)
            if (reading != opened) rememberExisting(reading)
        }
        val valid = items.filterNot { it.identity.conflict || it in conflicts }
        val unique = valid.filter { seen.add(it.canonicalKey()) }
        val room = if (importing) (MAX_ITEMS - current.items.size).coerceAtLeast(0) else unique.size
        val added = unique.take(room).map { it.checked() }
        return FavoriteImportPlan(
            current, added, FavoriteImportPreview(
                count = added.size, duplicates = valid.size - unique.size, invalid = decoded.invalid,
                conflicts = items.size - valid.size, overflow = unique.size - added.size,
            )
        )
    }

    /** 首读未完成时对用户的统一提示（导出/导入前置 guard、导入回调二次检查、ViewModel 入口共用）。 */
    const val LOADING_MESSAGE = "收藏仍在加载，请稍后再试"

    /** 选择器返回时 pending 快照丢失（Activity 重建）提示：绝不写入错配内容。 */
    const val EXPORT_STALE_MESSAGE = "收藏导出内容已失效，请重新导出"

    fun canTransfer(initialLoadDone: Boolean, status: FavoritesReadStatus): Boolean =
        initialLoadDone && status == FavoritesReadStatus.READY

    /**
     * 点击备份瞬间生成待写入 JSON 快照。
     * 首读未完成或生成结果为空/纯空白时返回 null（调用方提示且不启动选择器）。
     */
    fun exportSnapshot(initialLoadDone: Boolean, status: FavoritesReadStatus, buildJson: () -> String?): String? {
        if (!canTransfer(initialLoadDone, status)) return null
        return buildJson()?.takeIf { it.isNotBlank() }
    }

    /**
     * 取走 SAF 回调待写入的快照：null/空白都视为「内容已失效」，调用方只能提示、不得写文件。
     * 非空时返回原快照字符串。
     */
    fun pendingSnapshotOrNull(pending: String?): String? =
        pending?.takeIf { it.isNotBlank() }
}
