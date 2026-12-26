package app.blackcat.browser.data

data class ImportedBackupSummary(
    val historyCount: Int,
    val bookmarkCount: Int,
    val tabCount: Int,
    val searchProviderId: String
)
