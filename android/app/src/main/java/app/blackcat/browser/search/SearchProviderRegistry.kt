package app.blackcat.browser.search

class SearchProviderRegistry(providers: List<SearchProvider>, defaultProviderId: String) {
    private val registered = LinkedHashMap<String, SearchProvider>()
    var activeProviderId: String = defaultProviderId
        private set

    init {
        providers.forEach(::register)
        require(registered.containsKey(defaultProviderId)) { "Default search provider is not registered." }
    }
    fun register(provider: SearchProvider) {
        require(provider.id.isNotBlank())
        require(!registered.containsKey(provider.id)) { "Search provider already registered: ${provider.id}" }
        registered[provider.id] = provider
    }
    fun active(): SearchProvider = registered.getValue(activeProviderId)
    fun available(): List<SearchProvider> = registered.values.toList()
    fun select(providerId: String) {
        require(registered.containsKey(providerId)) { "Unknown search provider: $providerId" }
        activeProviderId = providerId
    }
}
