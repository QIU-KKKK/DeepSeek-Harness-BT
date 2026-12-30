package com.qiukkkk.btsearch.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * 阶段 21（审计次级）：健康探测纯策略，便于 JVM 单测直接锁定镜像回退语义。
 *
 * 旧实现把 CLM 镜像的 200..499 都当作「可用」并立即返回，导致 403/404/429 也显示成功并停止尝试后续镜像，
 * 但同一镜像的搜索接口并不可用。这里只把 2xx 视为健康；非 2xx 记录错误并继续下一个镜像；
 * 全部失败抛出最后一次错误（毫秒级、无网络依赖，由 [BtRepository.probeSource] 注入真实请求）。
 */
object HealthProbePolicy {
    // 只检查 RSS 外层结构，避免解析探测响应中的全部条目。
    private val rssStart = Regex("""^(?:<\?xml\b[^>]*\?>\s*)?<rss(?:\s[^>]*)?>\s*<channel(?:\s[^>]*?)?(/?)>""", RegexOption.IGNORE_CASE)
    private val rssEnd = Regex("""</channel>\s*</rss>$""", RegexOption.IGNORE_CASE)

    fun validateRss(body: String) {
        check(isValidRss(body)) { "HTTP 返回内容无效" }
    }

    fun isValidRss(body: String): Boolean {
        val text = body.trim { it.isWhitespace() || it == '\uFEFF' }
        val start = rssStart.find(text) ?: return false
        return if (start.groupValues[1] == "/") {
            text.substring(start.range.last + 1).trim().equals("</rss>", ignoreCase = true)
        } else {
            rssEnd.containsMatchIn(text)
        }
    }


    /** 空数组有效，门户 HTML、截断 JSON 和错误对象不能算健康。 */
    fun validateJson(source: String, body: String) {
        if (source == "torrents_csv") TorrentsCsvParser.parse(body) else jsonRows(source, body)
    }

    internal fun checkEnvelope(root: JsonObject, requireSuccess: Boolean, message: String) {
        if (requireSuccess || "success" in root) check(root["success"] == JsonPrimitive(true)) { message }
        val error = root["error"]
        check(error == null || error == JsonNull || error == JsonPrimitive(false) ||
            (error is JsonPrimitive && error.isString && error.content.isBlank())) { message }
    }

    internal fun rowTitle(row: JsonObject, field: String): String? {
        val text = row[field] as? JsonPrimitive ?: return null
        return text.content.takeIf { text.isString && it.isNotBlank() }
    }

    internal fun jsonRows(source: String, body: String): JsonArray {
        val root = try {
            Json.parseToJsonElement(body)
        } catch (_: IllegalArgumentException) {
            throw IllegalStateException("HTTP 返回内容无效")
        }
        val rows = when (source) {
            "animes" -> (root as? JsonObject)?.get("resources")
            "tpb" -> root
            "torrents_csv" -> when (root) {
                is JsonArray -> root
                is JsonObject -> {
                    checkEnvelope(root, false, "HTTP 返回内容无效")
                    root["torrents"]
                }
                else -> null
            }
            else -> error("Unknown JSON source")
        }
        check(rows is JsonArray) { "HTTP 返回内容无效" }
        return rows
    }

    private val animeEntry = Regex("""<div\b[^>]*\bclass\s*=\s*["']home_list_entry\b""", RegexOption.IGNORE_CASE)
    private val animeEmpty = Regex("""\bno\s+(?:search\s+)?results\b""", RegexOption.IGNORE_CASE)
    private val animeBrand = Regex("""\banime\s*tosho\b""", RegexOption.IGNORE_CASE)
    private val animePageTitle = Regex("""(?is)<(head|title)\b[^>]*>.*?(?:</\1\s*>|$)""")
    private val animeQueryHeading = Regex("""(?is)<(h[1-6])\b[^>]*>\s*search\s+results\s*:.*?</\1\s*>""")
    private val hiddenHtml = Regex("""(?is)<!--.*?(?:-->|$)|<(script|style|template)\b[^>]*>.*?(?:</\1\s*>|$)""")
    private val htmlTag = Regex("""<[^>]*>""")

    internal fun animeListing(raw: String): Pair<String, List<Int>> {
        val html = hiddenHtml.replace(raw, " ")
        val starts = animeEntry.findAll(html).map { it.range.first }.toList()
        if (starts.isEmpty()) {
            val text = htmlTag.replace(html, " ")
            // 站名可来自标题，空结果提示必须来自正文，排除标题和搜索词回显。
            val body = animeQueryHeading.replace(animePageTitle.replace(html, " "), " ")
            check((animeBrand.containsMatchIn(text) || html.contains("home_list")) &&
                animeEmpty.containsMatchIn(htmlTag.replace(body, " "))) { "AnimeTosho 返回异常页面" }
        }
        return html to starts
    }

    internal fun limeSearchUrl(query: String): String {
        val segment = java.net.URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        return "https://www.limetorrents.lol/searchrss/$segment/"
    }

    /** 只有 2xx 响应才算健康；3xx 重定向不算（请求默认跟随重定向，最终仍是 3xx 说明不可用）、4xx/5xx 不算。 */
    fun isHealthyStatus(code: Int): Boolean = code in 200..299

    /**
     * 依次探测 CLM 镜像：对每个镜像调用 [statusOf] 取得 HTTP 状态码。
     * - 首个 2xx 立即返回 `"HTTP <code> (<mirror>)"`；
     * - 非 2xx 记录 `IllegalStateException("HTTP <code>")` 并继续下一个镜像（不因 4xx 提前结束）；
     * - [statusOf] 抛出异常（证书错误、连接失败等）同样记录并继续；
     * - 全部失败抛出最后一次错误；没有镜像时抛 `IllegalStateException("所有镜像不可达")`。
     */
    fun probeClmMirrors(mirrors: List<String>, statusOf: (String) -> Int): String {
        var lastErr: Exception? = null
        for (mirror in mirrors) {
            try {
                val code = statusOf(mirror)
                if (isHealthyStatus(code)) return "HTTP $code ($mirror)"
                lastErr = IllegalStateException("HTTP $code")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: IllegalStateException("所有镜像不可达")
    }
}
