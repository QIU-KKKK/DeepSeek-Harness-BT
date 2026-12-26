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
import com.qiukkkk.btsearch.model.IconMode
import com.qiukkkk.btsearch.ui.screens.BtSearchApp
import com.qiukkkk.btsearch.ui.theme.BtSearchTheme
import com.qiukkkk.btsearch.vm.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var currentIconMode: IconMode = IconMode.SYSTEM
    private var lastAppliedNightAlias: Boolean? = null

    private val exportFavoritesLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val json = viewModel.exportFavoritesJson()
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            viewModel.showMessage("收藏夹已备份导出")
        } catch (e: Exception) {
            viewModel.showMessage("备份失败：${e.message ?: "写入错误"}")
        }
    }

    private val importFavoritesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val json = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            } ?: ""
            if (json.isBlank()) {
                viewModel.showMessage("所选文件为空")
                return@registerForActivityResult
            }
            viewModel.importFavoritesJson(json)
        } catch (e: Exception) {
            viewModel.showMessage("导入失败：${e.message ?: "读取错误"}")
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
                    onExportFavorites = ::launchExportFavorites,
                    onImportFavorites = ::launchImportFavorites,
                    onApplyIconMode = ::applyIconMode,
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        syncLauncherAlias(resolveDesiredDarkAlias(currentIconMode))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 保持流畅无重建；桌面图标在退回后台 onStop() 时安全同步，避免国产 ROM 前台杀进程
    }

    private fun launchExportFavorites() {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
        exportFavoritesLauncher.launch("bt-search-favorites-$stamp.json")
    }

    private fun launchImportFavorites() {
        importFavoritesLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
    }

    fun openMagnet(magnet: String) {
        if (magnet.isBlank()) {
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
        if (mode == IconMode.SYSTEM) {
            viewModel.showMessage("已设为随系统暗黑模式自动切换（退回桌面时自动同步）")
        } else {
            syncLauncherAlias(resolveDesiredDarkAlias(mode))
            viewModel.showMessage("桌面图标已切换（部分桌面需几秒刷新）")
        }
    }
}
