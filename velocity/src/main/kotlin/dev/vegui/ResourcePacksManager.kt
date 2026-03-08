package dev.vegui

class ResourcePacksManager(
    val conn: SupabaseConnection
) {

    private val resourcePacks: MutableList<ResourcePack> = ArrayList()
    private val applicableResourcePacks: MutableList<ResourcePackDeploy> = ArrayList()
    private var server: String? = null

    suspend fun init() {

        this.server = this.conn.plugin.config.getConfig("supabase.server").toString();

        this.resourcePacks.addAll(this.conn.resourcePackAPI.getApplicableResourcePacks(this.server));

        for (resourcePack in this.resourcePacks) {
            val latestDeployment = this.conn.resourcePackDeploymentsAPI.getLatestRPDeployment(resourcePack.id)
            if (latestDeployment != null) {
                this.applicableResourcePacks.add(latestDeployment)
            }
        }

        this.conn.plugin.logger.info("Loaded ${this.resourcePacks.size} resource packs, ${this.applicableResourcePacks.size} are applicable to this server (${this.server})")

    }

    suspend fun reload() {
        this.resourcePacks.clear()
        this.applicableResourcePacks.clear()
        init()
    }

    suspend fun getLatestDeploymentForPack(packId: String): ResourcePackDeploy? {
        val pack = this.resourcePacks.firstOrNull { it.id.toString() == packId } ?: return null
        return this.conn.resourcePackDeploymentsAPI.getLatestRPDeployment(pack.id)
    }

    fun getApplicableResourcePacks(): List<ResourcePackDeploy> {
        return this.applicableResourcePacks
    }

}