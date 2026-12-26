package app.blackcat.browser.data

/** Minimal non-private tab snapshot. It intentionally stores no form values or site content. */
data class OpenTabRecord(
    val url: String,
    val title: String,
    val isSelected: Boolean
)
