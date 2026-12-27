package com.qiukkkk.btsearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 17 回归：LauncherLight / LauncherDark 桌面图标别名只能在「真正退后台」时同步。
 *
 * 系统字号变化（fontScale 不在 configChanges 内）会重建 Activity。重建时旧实例的 onStop()
 * 若把当前正在重启的入口别名禁用掉，系统会把任务移出前台 —— 实测「浅色启动 → 切深色 →
 * 字号 1.0→2.0」直接掉回桌面（无崩溃，任务从 recents 消失）。因此 onStop 必须用
 * `isChangingConfigurations` 排除配置变更重建，只在真实退后台时同步别名。
 */
class LauncherAliasLifecyclePolicyTest {

    private fun sourceFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("bt-search-android/$relative"),
            File("../$relative"),
            File("../bt-search-android/$relative"),
            File(System.getProperty("user.dir") ?: ".", relative),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到源文件 $relative（cwd=${File(".").absolutePath}）")
    }

    private fun mainActivity(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/MainActivity.kt")
            .readText(Charsets.UTF_8)

    private fun manifest(): String =
        sourceFile("app/src/main/AndroidManifest.xml")
            .readText(Charsets.UTF_8)

    /** 截取函数/方法（含签名与花括号函数体）；只用于源码契约检查。 */
    private fun extractFunction(source: String, signatureStart: String): String {
        val start = source.indexOf(signatureStart)
        require(start >= 0) { "找不到签名：$signatureStart" }
        val braceOpen = source.indexOf('{', start)
        require(braceOpen >= 0) { "找不到函数体：$signatureStart" }
        return source.substring(start, matchBrace(source, braceOpen) + 1)
    }

    /** 从 `{` 位置开始做花括号配对，返回配对 `}` 的下标。 */
    private fun matchBrace(source: String, braceOpen: Int): Int {
        require(source[braceOpen] == '{') { "起点不是花括号" }
        var depth = 0
        var i = braceOpen
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        error("函数花括号未闭合（起点 $braceOpen）")
    }

    /** 取 `if (...) { ... }` 的完整 then 块（从 if 条件到配对右花括号）。 */
    private fun ifBlock(source: String, ifIndex: Int): String {
        val braceOpen = source.indexOf('{', ifIndex)
        require(braceOpen >= 0) { "if 语句没有花括号块" }
        return source.substring(ifIndex, matchBrace(source, braceOpen) + 1)
    }

    @Test
    fun onStop_syncsLauncherAliasOnlyWhenNotChangingConfigurations() {
        val body = extractFunction(mainActivity(), "override fun onStop()")

        val superIdx = body.indexOf("super.onStop()")
        val guardIdx = body.indexOf("if (!isChangingConfigurations)")
        assertTrue("onStop 必须先调用 super.onStop()", superIdx >= 0)
        assertTrue("onStop 必须用 isChangingConfigurations 排除配置变更重建", guardIdx > superIdx)

        val guardBlock = ifBlock(body, guardIdx)
        assertTrue(
            "alias 同步必须放在 !isChangingConfigurations 分支内",
            guardBlock.contains("syncLauncherAlias(resolveDesiredDarkAlias(currentIconMode))"),
        )
        assertEquals(
            "onStop 只能有一处 alias 同步，且必须被 isChangingConfigurations 守卫",
            1,
            Regex("syncLauncherAlias\\(").findAll(body).count(),
        )
    }

    @Test
    fun onConfigurationChanged_neverTouchesLauncherAlias() {
        val body = extractFunction(mainActivity(), "override fun onConfigurationChanged(")
        assertFalse("uiMode 原地变化时不能在前台切换 alias", body.contains("syncLauncherAlias("))
        assertFalse("uiMode 原地变化时不能直接改组件启用状态", body.contains("setComponentEnabledSetting("))

        // fontScale 不在 configChanges 中 → 字号变化必然重建 Activity（走 onStop），
        // 这正是必须加 isChangingConfigurations 守卫的原因；如未来把 fontScale 加入 configChanges，
        // 需要同步复核本测试与 Compose 对大字号/深色的原地重组行为。
        val m = manifest()
        assertTrue("MainActivity 仍只声明 uiMode 为自处理配置变化", m.contains("android:configChanges=\"uiMode\""))
        assertFalse("fontScale 不应被声明为 configChanges（当前策略依赖重建）", m.contains("fontScale"))
        assertTrue("两个互斥的桌面入口别名必须都存在", m.contains("android:name=\".LauncherLight\""))
        assertTrue("两个互斥的桌面入口别名必须都存在", m.contains("android:name=\".LauncherDark\""))
    }

    @Test
    fun realBackground_stillSyncsAlias_andApplyIconModeDefersToOnStop() {
        val full = mainActivity()

        // 真正退后台时仍会同步（守卫不能误删同步逻辑）。
        val onStop = extractFunction(full, "override fun onStop()")
        assertTrue(onStop.contains("syncLauncherAlias(resolveDesiredDarkAlias(currentIconMode))"))

        // 同步动作仍带 DONT_KILL_APP，且先启用目标 alias 再禁用旧 alias。
        val sync = extractFunction(full, "private fun syncLauncherAlias(")
        assertEquals(2, Regex("PackageManager\\.DONT_KILL_APP").findAll(sync).count())
        val enableCall = sync.indexOf("COMPONENT_ENABLED_STATE_ENABLED,")
        val disableCall = sync.indexOf("COMPONENT_ENABLED_STATE_DISABLED,")
        assertTrue("必须先启用目标 alias", enableCall >= 0)
        assertTrue("必须再禁用旧 alias", disableCall > enableCall)

        // 用户在设置里显式指定图标模式时只记录目标，绝不在前台切 alias（否则当前任务会被系统移出前台）。
        val apply = extractFunction(full, "fun applyIconMode(")
        assertTrue(apply.contains("currentIconMode = mode"))
        assertFalse("applyIconMode 不得在前台调用 syncLauncherAlias", apply.contains("syncLauncherAlias("))
        assertFalse("applyIconMode 不得在前台直接改组件启用状态", apply.contains("setComponentEnabledSetting("))
        listOf("IconMode.SYSTEM", "IconMode.DARK", "IconMode.LIGHT").forEach { branch ->
            assertTrue("缺少 $branch 的提示分支", apply.contains(branch))
        }
        assertFalse("固定图标模式不应再承诺立即切换", apply.contains("桌面图标已切换"))
        assertTrue("显式图标模式应提示退回桌面后生效", apply.contains("退回桌面时生效"))
    }
}
