package app.blackcat.browser.core

import java.net.URI
import java.net.URLDecoder

/** Resolves a safe display name from HTTP metadata without trusting server paths. */
object DownloadFileName {
    private val extendedName = Regex("""(?i)filename\*\s*=\s*UTF-8''([^;]+)""")
    private val plainName = Regex("""(?i)filename\s*=\s*(?:"([^"]*)"|([^;]+))""")

    fun fromResponse(url: String, contentDisposition: String?, mimeType: String?): String {
        val headerCandidate = contentDisposition?.let { header ->
            extendedName.find(header)?.groupValues?.getOrNull(1)
                ?: plainName.find(header)?.let {
                    it.groupValues.getOrNull(1)?.takeIf(String::isNotBlank)
                        ?: it.groupValues.getOrNull(2)?.trim()?.trim('"')
                }
        }
        val fromHeader = headerCandidate?.let(::decode)
        val fromUrl = runCatching {
            URI(url).rawPath?.substringAfterLast('/')?.takeIf(String::isNotBlank)?.let(::decode)
        }.getOrNull()
        val base = safeBaseName(fromHeader ?: fromUrl ?: "download")
        val extension = extensionForMime(mimeType)
        return if (!base.contains('.') && extension != null) "$base.$extension" else base
    }

    private fun decode(value: String): String = runCatching {
        URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8.name())
    }.getOrDefault(value)

    private fun safeBaseName(value: String): String {
        val leaf = value.substringAfterLast('/').substringAfterLast('\\')
        val safe = leaf
            .replace('/', '_')
            .replace('\\', '_')
            .filter { it >= ' ' && it != '\u007f' }
            .replace(Regex("""[<>:"|?*]"""), "_")
            .trim()
            .trim('.')
            .take(120)
        return safe.ifBlank { "download" }
    }

    private fun extensionForMime(mimeType: String?): String? = when {
        mimeType.equals("application/pdf", ignoreCase = true) -> "pdf"
        mimeType.equals("image/jpeg", ignoreCase = true) -> "jpg"
        mimeType.equals("image/png", ignoreCase = true) -> "png"
        mimeType.equals("image/webp", ignoreCase = true) -> "webp"
        mimeType.equals("text/plain", ignoreCase = true) -> "txt"
        mimeType.equals("application/zip", ignoreCase = true) -> "zip"
        mimeType.equals("application/json", ignoreCase = true) -> "json"
        else -> null
    }
}
