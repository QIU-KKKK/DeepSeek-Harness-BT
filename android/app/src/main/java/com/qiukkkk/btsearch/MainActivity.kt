package com.qiukkkk.btsearch

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import com.qiukkkk.btsearch.data.BackupProblem
import com.qiukkkk.btsearch.data.FavoriteFileTransfers
import com.qiukkkk.btsearch.data.FavoritesTransferPolicy
import com.qiukkkk.btsearch.data.FavoritesSnapshot
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.ResultsExport
import com.qiukkkk.btsearch.model.IconMode
import com.qiukkkk.btsearch.ui.screens.BtSearchApp
import com.qiukkkk.btsearch.ui.screens.FavoriteFileDialog
import com.qiukkkk.btsearch.ui.theme.BtSearchTheme
import com.qiukkkk.btsearch.vm.MainViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var currentIconMode: IconMode = IconMode.SYSTEM
    private var lastAppliedNightAlias: Boolean? = null

    /**
     * 点击导出瞬间生成的文本快照，等待 SAF 选择器返回后再写入。
     * 不写入 prefs/磁盘；选择器取消时清空，重复点击覆盖为最新快照。
     * Activity 重建时允许丢失：若随后仍收到 uri，只提示重新导出，绝不写入错配内容。
     */
    private var pendingResultsExport: ResultsExport.Snapshot? = null

    /**
     * 点击「备份 JSON」瞬间生成的收藏 JSON 快照，等待 SAF 选择器返回后再写入。
     * 不写入 prefs/磁盘；取消/成功/失败都清空，重复点击覆盖为最新快照。
     * 首读未完成时不会生成（state.favorites 只是初始空列表）；Activity 重建丢失时回调只提示重新导出，绝不写文件。
     */
    private var pendingFavoritesExport: String? = null
    private var pendingFavoritesImport: FavoritesSnapshot? = null
    private val favoriteFiles by lazy { FavoriteFileTransfers(lifecycleScope, viewModel::showMessage) }
    private var chooseBackupAgain: (() -> Unit)? = null

    // 损坏原件与正常 JSON 备份使用不同的快照、文件名和选择器，不替用户选保存位置。
    private var pendingOriginalFavorites: String? = null

    private val exportResultsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument(ResultsExport.MIME_TYPE)
    ) { uri: Uri? ->
        // 先取走快照并清空 pending：取消/成功/失败都不残留，重复点击以最后一次为准。
        val pending = pendingResultsExport
        pendingResultsExport = null
        if (uri == null) {
            // 用户取消选择：不报错、不写文件。
            return@registerForActivityResult
        }
        if (pending == null) {
            // 选择器打开期间 Activity 重建导致 pending 丢失：不写入任何错配内容。
            viewModel.showMessage("导出内容已失效，请重新导出")
            return@registerForActivityResult
        }
        try {
            val out = contentResolver.openOutputStream(uri)
                ?: throw IOException("无法打开目标文件")
            out.use { stream ->
                // UTF-8 无 BOM。
                stream.write(pending.text.toByteArray(Charsets.UTF_8))
                stream.flush()
            }
            viewModel.showMessage("已导出 ${pending.count} 条结果")
        } catch (e: Exception) {
            viewModel.showMessage("导出失败：${e.message ?: "写入错误"}")
        }
    }

    private val exportFavoritesLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        // 取走同一次选择的快照与另存入口。取消/重建/重复回调都不能重用上一次的目标。
        val pending = FavoritesTransferPolicy.pendingSnapshotOrNull(pendingFavoritesExport)
        pendingFavoritesExport = null
        val chooseAgain = chooseBackupAgain
        chooseBackupAgain = null
        if (uri == null) {
            // 用户取消选择：不报错、不写文件。
            return@registerForActivityResult
        }
        if (pending == null) {
            // 选择器打开期间 Activity 重建导致 pending 丢失：不写入任何错配内容，也不重新生成快照。
            viewModel.showMessage(FavoritesTransferPolicy.EXPORT_STALE_MESSAGE)
            return@registerForActivityResult
        }
        if (chooseAgain == null) {
            viewModel.showMessage(FavoritesTransferPolicy.EXPORT_STALE_MESSAGE)
            return@registerForActivityResult
        }
        favoriteFiles.writeExport(
            failure = "备份失败：请检查写入权限和剩余空间。可以用同一份收藏快照重新选择位置。",
            success = "收藏夹已备份导出",
            chooseAgain = chooseAgain,
        ) {
            val out = contentResolver.openOutputStream(uri) ?: throw IOException("无法打开目标文件")
            out.use { stream ->
                stream.write(pending.toByteArray(Charsets.UTF_8))
                stream.flush()
            }
        }
    }

    private val importFavoritesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val opened = pendingFavoritesImport
        pendingFavoritesImport = null
        if (uri == null) return@registerForActivityResult
        if (opened == null) {
            viewModel.showMessage("导入会话已失效，请重新选择备份文件")
            return@registerForActivityResult
        }
        // 选择器期间若已重建或原件不可信，绝不能拿临时空库做合并。
        if (!viewModel.requireFavoritesReady()) return@registerForActivityResult
        val reading = viewModel.state.value.favoritesSnapshot
        favoriteFiles.importFile(
            failure = "导入失败：无法读取备份文件。请检查读取权限，重试或重新选择文件。",
            read = {
                val stream = contentResolver.openInputStream(uri) ?: throw IOException("无法读取所选文件")
                val json = stream.use { FavoritesTransferPolicy.readBackup(it) }
                if (json.isBlank()) throw BackupProblem("所选文件为空")
                json
            },
            deliver = { json -> viewModel.importFavoritesJson(json, opened, reading) },
        )
    }

    private val originalFavoritesLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val original = pendingOriginalFavorites
        pendingOriginalFavorites = null
        if (uri == null) return@registerForActivityResult
        if (original.isNullOrEmpty()) {
            viewModel.showMessage("原始内容已失效，请重新另存")
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = contentResolver.openOutputStream(uri) ?: throw IOException()
                    output.use { it.write(original.toByteArray(Charsets.UTF_8)) }
                }
                viewModel.showMessage("已另存收藏原件，未修改本机收藏")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                viewModel.showMessage("无法另存收藏原件，请更换保存位置后重试")
            }
        }
    }

    private fun launchOriginalFavoritesExport() {
        val raw = viewModel.originalFavoritesSnapshot() ?: return
        pendingOriginalFavorites = raw
        try {
            originalFavoritesLauncher.launch("bt-search-favorites-original-${System.currentTimeMillis()}.txt")
        } catch (_: Exception) {
            pendingOriginalFavorites = null
            viewModel.showMessage("无法打开保存位置，请稍后重试")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        currentIconMode = viewModel.state.value.prefs.iconMode
        lastAppliedNightAlias = try {
            val darkComp = ComponentName(this, "$packageName.LauncherDark")
            packageManager.getComponentEnabledSetting(darkComp) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } catch (_: Exception) {
            null
        }

        setContent {
            val state by viewModel.state.collectAsState()
            currentIconMode = state.prefs.iconMode
            BtSearchTheme(prefs = state.prefs) {
                BtSearchApp(
                    viewModel = viewModel,
                    onOpenMagnet = ::openMagnet,
                    onOpenUrl = ::openUrl,
                    onCopy = ::copyToClipboard,
                    onShare = { text -> shareText(text) },
                    onExportResults = ::launchExportResults,
                    onExportFavorites = ::launchExportFavorites,
                    onExportOriginalFavorites = ::launchOriginalFavoritesExport,
                    onImportFavorites = ::launchImportFavorites,
                    onApplyIconMode = ::applyIconMode,
                )
                val transfer by favoriteFiles.state.collectAsState()
                transfer?.let { displayed ->
                    FavoriteFileDialog(
                        status = displayed,
                        onDismiss = {
                            if (displayed.error == null) favoriteFiles.cancel(displayed)
                            else favoriteFiles.finishFailure(displayed, retryNow = false)
                        },
                        onRetry = {
                            val ready = !displayed.importing || viewModel.requireFavoritesReady()
                            favoriteFiles.finishFailure(displayed, retryNow = ready)
                        },
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // 系统字号/密度等配置变化会重建 Activity（fontScale 不在 configChanges 内）：
        // 重建过程中的 onStop 不是真正退后台，此时切换桌面图标别名会禁掉当前正在重启的入口，
        // 任务会被系统移出前台（实测 dark + 2.0x 切回 1.0x 时直接掉回桌面）。
        // 只在非配置变更的真实退后台时同步图标别名；uiMode 变化本身由 onConfigurationChanged 原地处理。
        if (!isChangingConfigurations) {
            syncLauncherAlias(resolveDesiredDarkAlias(currentIconMode))
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 保持流畅无重建；桌面图标在退回后台 onStop() 时安全同步，避免国产 ROM 前台杀进程
    }

    private fun launchExportFavorites() {
        if (favoriteFiles.state.value != null || pendingFavoritesExport != null || pendingFavoritesImport != null) {
            viewModel.showMessage("请等待当前文件操作完成")
            return
        }
        // 前置 guard：首读未完成时 state.favorites 只是初始空列表，绝不能生成「空备份」覆盖已有备份。
        if (!viewModel.requireFavoritesReady()) {
            pendingFavoritesExport = null
            return
        }
        // 先捕获用户点击时的原件，后台编码和核对字节数后才允许打开目标文件。
        val s = viewModel.state.value
        favoriteFiles.prepareExport(
            encode = {
                FavoritesTransferPolicy.exportSnapshot(s.initialLoadDone, s.favoritesReadStatus) {
                    viewModel.exportFavoritesJson(s)
                }
            },
            chooseDestination = { json ->
                // 失败后只重新选目标。重试的是最初那份字节内容，不会用此时的收藏重新生成。
                fun choose() {
                    pendingFavoritesExport = json
                    chooseBackupAgain = ::choose
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
                    try {
                        exportFavoritesLauncher.launch("bt-search-favorites-$stamp.json")
                    } catch (_: Exception) {
                        pendingFavoritesExport = null
                        chooseBackupAgain = null
                        viewModel.showMessage("无法打开保存位置：请稍后重试")
                    }
                }
                choose()
            },
        )
    }

    /**
     * 结果导出入口：先在点击瞬间同步生成全量筛选结果的文本快照并存入 pending，
     * 再打开 SAF 让用户选择保存位置（MIME text/plain，建议文件名 bt-results-YYYYMMDD-HHmm.txt）。
     * 之后用户改筛选/排序只会改 UiState，不会影响已经拍下的快照。
     */
    private fun launchExportResults() {
        val snapshot = try {
            viewModel.buildResultsExportSnapshot()
        } catch (e: Exception) {
            pendingResultsExport = null
            viewModel.showMessage("导出失败：${e.message ?: "生成内容错误"}")
            return
        }
        if (snapshot == null || snapshot.count <= 0 || snapshot.text.isBlank()) {
            pendingResultsExport = null
            viewModel.showMessage(ResultsExport.NO_RESULTS_NOTICE)
            return
        }
        // 重复点击：直接覆盖 pending 为最新快照。
        pendingResultsExport = snapshot
        try {
            exportResultsLauncher.launch(snapshot.fileName)
        } catch (e: Exception) {
            pendingResultsExport = null
            viewModel.showMessage("无法打开保存位置：${e.message ?: "未知错误"}")
        }
    }

    private fun launchImportFavorites() {
        // 前置 guard：首读未完成时不能以初始空收藏为基线合并导入。
        if (pendingFavoritesImport != null || pendingFavoritesExport != null || favoriteFiles.state.value != null) {
            viewModel.showMessage("请等待当前文件操作完成")
            return
        }
        if (!viewModel.requireFavoritesReady()) return
        pendingFavoritesImport = viewModel.state.value.favoritesSnapshot
        try {
            importFavoritesLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        } catch (_: Exception) {
            pendingFavoritesImport = null
            viewModel.showMessage("无法打开文件选择器，请稍后重试")
        }
    }

    fun openMagnet(magnet: String) {
        if (magnet.isBlank() || HashAndFormat.resolveIdentity(null, magnet).magnet != magnet) {
            viewModel.showMessage("无效的磁力链接")
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(magnet)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            copyToClipboard(magnet, "未找到支持磁力链接的应用，已自动复制链接")
        } catch (e: Exception) {
            copyToClipboard(magnet, "无法直接打开磁力，已复制：${e.message ?: ""}")
        }
    }

    fun openUrl(url: String) {
        if (url.isBlank()) return
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            copyToClipboard(url, "未找到浏览器，已复制链接")
        } catch (e: Exception) {
            viewModel.showMessage("打开链接失败：${e.message ?: "未知错误"}")
        }
    }

    fun copyToClipboard(text: String, toastMsg: String = "已复制到剪贴板") {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("bt-search", text))
        // 复制反馈统一走应用内 Snackbar（由 BtSearchApp 动态避让底部导航/多选岛/IME），不再弹系统 Toast。
        if (toastMsg.isNotBlank()) {
            viewModel.showMessage(toastMsg)
        }
    }

    private fun shareText(text: String, title: String = "分享资源") {
        if (text.isBlank()) {
            viewModel.showMessage("没有可分享的内容")
            return
        }
        try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(sendIntent, title))
        } catch (_: Exception) {
            copyToClipboard(text, "无法打开分享面板，已复制内容")
        }
    }

    private fun resolveDesiredDarkAlias(mode: IconMode): Boolean = when (mode) {
        IconMode.DARK -> true
        IconMode.LIGHT -> false
        IconMode.SYSTEM ->
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }

    private fun syncLauncherAlias(targetDark: Boolean) {
        if (lastAppliedNightAlias == targetDark) return
        try {
            val pm = packageManager
            val pkg = packageName
            val light = ComponentName(pkg, "$pkg.LauncherLight")
            val dark = ComponentName(pkg, "$pkg.LauncherDark")
            val target = if (targetDark) dark else light
            val other = if (targetDark) light else dark

            if (pm.getComponentEnabledSetting(target) !=
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            ) {
                pm.setComponentEnabledSetting(
                    target,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP,
                )
                pm.setComponentEnabledSetting(
                    other,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
            lastAppliedNightAlias = targetDark
        } catch (_: Exception) {
            // 部分 ROM 限制后台修改组件状态，忽略以免崩溃
        }
    }

    fun applyIconMode(mode: IconMode) {
        currentIconMode = mode
        // 前台直接 setComponentEnabledSetting 会禁掉当前任务正在使用的入口别名，系统随即把任务移出前台
        // （实测点「固定暗黑星空」直接掉回桌面）。这里只记录目标模式，等真正退后台时由 onStop 同步；
        // 配置变化重建（isChangingConfigurations）不算退后台，不会提前切换。
        when (mode) {
            IconMode.SYSTEM ->
                viewModel.showMessage("已设为随系统暗黑模式自动切换（退回桌面时自动同步）")
            IconMode.DARK ->
                viewModel.showMessage("已设为固定暗黑图标（退回桌面时生效）")
            IconMode.LIGHT ->
                viewModel.showMessage("已设为固定浅色图标（退回桌面时生效）")
        }
    }
}
