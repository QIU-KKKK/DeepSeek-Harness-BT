package com.qiukkkk.btsearch

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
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

        setContent {
            val state by viewModel.state.collectAsState()
            BtSearchTheme(prefs = state.prefs) {
                BtSearchApp(
                    viewModel = viewModel,
                    onOpenMagnet = ::openMagnet,
                    onOpenUrl = ::openUrl,
                    onCopy = ::copyToClipboard,
                    onExportFavorites = ::launchExportFavorites,
                    onImportFavorites = ::launchImportFavorites,
                    onApplyIconMode = ::applyIconMode,
                )
            }
        }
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
        if (toastMsg.isNotBlank()) {
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
        }
    }

    fun applyIconMode(mode: IconMode) {
        try {
            val pm = packageManager
            val pkg = packageName
            val systemComp = ComponentName(pkg, "$pkg.MainActivity")
            val lightComp = ComponentName(pkg, "$pkg.LauncherLight")
            val darkComp = ComponentName(pkg, "$pkg.LauncherDark")

            fun setEnabled(comp: ComponentName, enabled: Boolean) {
                val state = if (enabled) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
                pm.setComponentEnabledSetting(comp, state, PackageManager.DONT_KILL_APP)
            }

            when (mode) {
                IconMode.SYSTEM -> {
                    setEnabled(systemComp, true)
                    setEnabled(lightComp, false)
                    setEnabled(darkComp, false)
                }
                IconMode.LIGHT -> {
                    setEnabled(lightComp, true)
                    setEnabled(systemComp, false)
                    setEnabled(darkComp, false)
                }
                IconMode.DARK -> {
                    setEnabled(darkComp, true)
                    setEnabled(systemComp, false)
                    setEnabled(lightComp, false)
                }
            }
            viewModel.showMessage("桌面图标已切换为「${mode.label}」，返回桌面稍候生效")
        } catch (e: Exception) {
            viewModel.showMessage("切换图标失败：${e.message ?: "系统限制"}")
        }
    }
}
