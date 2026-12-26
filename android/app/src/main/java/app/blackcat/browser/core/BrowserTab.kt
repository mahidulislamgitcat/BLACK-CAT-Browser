package app.blackcat.browser.core

import app.blackcat.browser.engine.BrowserEngineSession
import java.util.UUID

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val engineId: String,
    val session: BrowserEngineSession,
    var title: String = "New tab",
    var url: String = "",
    val isPrivate: Boolean = false
)
