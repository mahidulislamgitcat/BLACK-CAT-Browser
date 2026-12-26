package app.blackcat.browser.data

data class DownloadRecord(
    val sourceUrl: String,
    val fileName: String,
    val mimeType: String,
    val contentUri: String,
    val completedAt: Long,
    val sizeBytes: Long
)
