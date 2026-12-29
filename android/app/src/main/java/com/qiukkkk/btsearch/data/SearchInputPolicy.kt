package com.qiukkkk.btsearch.data

import java.util.Locale

/**
 * 阶段 84：Android 端搜索输入边界规范化（与桌面端 server.py、插件端 index.js 阶段 82/83 对齐）。
 *
 * - 关键词上限 200 字符（防粘贴超长文本导致上游 URL 414 或历史膨胀）；
 * - 清理控制字符（\r/\n/\t 转为空格，其余 ASCII 控制符剔除）；
 * - 来源标识去首尾空白并统一小写，非法或纯空白回退 "all"。
 */
object SearchInputPolicy {
    const val MAX_QUERY_LENGTH = 200

    private fun stripControlChars(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch == '\r' || ch == '\n' || ch == '\t' -> sb.append(' ')
                ch.code < 0x20 || ch.code == 0x7F -> continue
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * 输入框实时编辑/粘贴时的轻量规范化：清理控制字符并限制最大 200 字符，
     * 保留用户正在输入的尾部空格，不打断正常分词键入。
     */
    fun normalizeQueryInput(raw: String): String {
        val cleaned = stripControlChars(raw)
        return if (cleaned.length > MAX_QUERY_LENGTH) cleaned.substring(0, MAX_QUERY_LENGTH) else cleaned
    }

    /**
     * 发起搜索、重查与写入历史时的最终关键词规范化：
     * 清理控制字符、去首尾空白、截断至 200 字符并再次去尾空白。
     */
    fun normalizeQuery(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val trimmed = stripControlChars(raw).trim()
        if (trimmed.isEmpty()) return ""
        val capped = if (trimmed.length > MAX_QUERY_LENGTH) trimmed.substring(0, MAX_QUERY_LENGTH) else trimmed
        return capped.trim()
    }

    /** 规范化单个来源 ID（去空白 + ASCII 小写），纯空白返回空串。 */
    fun normalizeSourceId(raw: String?): String =
        raw?.trim()?.lowercase(Locale.ROOT).orEmpty()

    /**
     * 规范化搜索目标来源：支持 "all" / "multi" / 合法来源 ID，
     * 纯空白或未知来源统一回退 [SourceFilterPolicy.ALL_SOURCE_KEY]（"all"）。
     */
    fun normalizeTargetSource(raw: String?, validSourceIds: Set<String>): String {
        val normalized = normalizeSourceId(raw)
        return if (
            normalized == SourceFilterPolicy.ALL_SOURCE_KEY ||
            normalized == "multi" ||
            normalized in validSourceIds
        ) {
            normalized
        } else {
            SourceFilterPolicy.ALL_SOURCE_KEY
        }
    }
}
