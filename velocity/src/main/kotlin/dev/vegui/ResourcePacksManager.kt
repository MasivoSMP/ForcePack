package dev.vegui

class ResourcePacksManager(
    val conn: SupabaseConnection
) {

    private val resourcePacksBySlug: MutableMap<String, ResourcePack> = HashMap()
    private val resourcePacksById: MutableMap<String, ResourcePack> = HashMap()
    private val branchCache: MutableMap<String, ResolvedResourcePack> = HashMap()
    private var network: String? = null

    suspend fun init() {

        // Prefer supabase.network; fallback to legacy supabase.server for compatibility.
        this.network = this.conn.plugin.config.getString("supabase.network")
            ?: this.conn.plugin.config.getString("supabase.server")

        val packs = this.conn.resourcePackAPI.getApplicableResourcePacks(this.network)
        for (resourcePack in packs) {
            val previous = this.resourcePacksBySlug.put(resourcePack.slug, resourcePack)
            if (previous != null) {
                conn.plugin.logger.warn("Duplicate resource pack slug '{}' detected for network '{}'. Keeping the latest fetched one.", resourcePack.slug, this.network)
            }
            this.resourcePacksById[resourcePack.id.toString()] = resourcePack
        }

        this.conn.plugin.logger.info("Loaded ${this.resourcePacksBySlug.size} resource packs for network (${this.network})")

    }

    suspend fun reload() {
        this.resourcePacksBySlug.clear()
        this.resourcePacksById.clear()
        this.branchCache.clear()
        init()
    }

    fun getDefaultBranch(): String {
        return this.conn.plugin.config.getString("supabase.default-branch", "master")
    }

    fun getResourcePackBySlug(slug: String, branch: String?): ResolvedResourcePack? {
        val effectiveBranch = branch ?: getDefaultBranch()
        val cacheKey = "$slug@$effectiveBranch"
        val cached = this.branchCache[cacheKey]
        if (cached != null) return cached

        val pack = this.resourcePacksBySlug[slug] ?: return null
        val deployment = this.conn.resourcePackDeploymentsAPI.getLatestDeploymentSync(pack.id, effectiveBranch) ?: return null
        val resolved = ResolvedResourcePack(pack, deployment)
        this.branchCache[cacheKey] = resolved
        return resolved
    }

    fun hasPackSlug(slug: String): Boolean {
        return this.resourcePacksBySlug.containsKey(slug)
    }

    fun hasPack(packId: String): Boolean {
        return this.resourcePacksById.containsKey(packId)
    }

    fun getApplicableResourcePacks(): List<ResolvedResourcePack> {
        return this.resourcePacksBySlug.values.toList()
            .mapNotNull { getResourcePackBySlug(it.slug, getDefaultBranch()) }
    }

}
