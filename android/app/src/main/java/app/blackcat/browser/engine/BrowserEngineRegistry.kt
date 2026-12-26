package app.blackcat.browser.engine

/** Register additional adapters here later (for example, Blink or WebKit). */
class BrowserEngineRegistry(engines: List<BrowserEngine>, defaultEngineId: String) {
    private val registered = LinkedHashMap<String, BrowserEngine>()
    var activeEngineId: String = defaultEngineId
        private set

    init {
        engines.forEach(::register)
        require(registered.containsKey(defaultEngineId)) { "Default rendering engine is not registered." }
    }

    fun register(engine: BrowserEngine) {
        require(engine.id.isNotBlank())
        require(!registered.containsKey(engine.id)) { "Engine already registered: ${engine.id}" }
        registered[engine.id] = engine
    }
    fun active(): BrowserEngine = registered.getValue(activeEngineId)
    fun available(): List<BrowserEngine> = registered.values.toList()
    fun select(engineId: String) {
        require(registered.containsKey(engineId)) { "Rendering engine is not installed: $engineId" }
        activeEngineId = engineId
    }
}
