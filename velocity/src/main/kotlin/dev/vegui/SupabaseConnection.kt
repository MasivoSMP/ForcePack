package dev.vegui

import com.convallyria.forcepack.velocity.ForcePackVelocity
import dev.vegui.SupabaseFactory.create
import dev.vegui.api.ResourcePackAPI
import dev.vegui.api.ResourcePackDeploymentsAPI
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.runBlocking

class SupabaseConnection(val plugin: ForcePackVelocity) {
    var url: String? = null
    var key: String? = null
    val resourcePackAPI: ResourcePackAPI
    val resourcePackDeploymentsAPI: ResourcePackDeploymentsAPI
    val resourcePacksManager: ResourcePacksManager = ResourcePacksManager(this)

    var client: SupabaseClient? = null


    init {
        loadConfig()
        createClient();

        this.resourcePackAPI = ResourcePackAPI(this)
        this.resourcePackDeploymentsAPI = ResourcePackDeploymentsAPI(this)
    }

    private fun loadConfig() {
        this.url = this.plugin.config.getConfig("supabase.url")?.toString();
        this.key = this.plugin.config.getConfig("supabase.key")?.toString();
    }

    private fun createClient() {
        if(this.url == null || this.key == null) {
            plugin.logger.error("Supabase URL or Key is not set in config")
            return
        }

        try {
            this.client = create(this.url as String, this.key as String)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun init() {

        if(this.client == null) {
            println("Failed to connect to Supabase")
            return
        }
        this.resourcePacksManager.init()

    }

    suspend fun reload() {
        loadConfig();
        createClient();
        this.resourcePacksManager.reload()
    }

    fun initSync() {
        runBlocking {
            init()
        }
    }

    fun reloadSync() {
        runBlocking {
            reload()
        }
    }
}