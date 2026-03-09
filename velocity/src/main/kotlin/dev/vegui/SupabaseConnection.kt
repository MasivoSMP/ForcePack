package dev.vegui

import com.convallyria.forcepack.velocity.ForcePackVelocity
import dev.vegui.SupabaseFactory.create
import dev.vegui.api.ResourcePackAPI
import dev.vegui.api.ResourcePackDeploymentsAPI
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.broadcastFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicBoolean

class SupabaseConnection(val plugin: ForcePackVelocity) {
    var url: String? = null
    var key: String? = null
    val resourcePackAPI: ResourcePackAPI
    val resourcePackDeploymentsAPI: ResourcePackDeploymentsAPI
    val resourcePacksManager: ResourcePacksManager = ResourcePacksManager(this)

    var client: SupabaseClient? = null
    private val realtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var realtimeJob: Job? = null
    private val reloadQueued = AtomicBoolean(false)
    private var subscribedChannelName: String? = null
    private var subscribedEventName: String? = null
    private var subscribedPrivateChannel: Boolean? = null


    init {
        loadConfig()
        createClient()

        this.resourcePackAPI = ResourcePackAPI(this)
        this.resourcePackDeploymentsAPI = ResourcePackDeploymentsAPI(this)
    }

    private fun loadConfig() {
        this.url = this.plugin.config.getString("supabase.url")
        this.key = this.plugin.config.getString("supabase.service-key")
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
        startRealtimeSubscription()

    }

    suspend fun reload() {
        val previousUrl = this.url
        val previousKey = this.key
        val previousChannelName = subscribedChannelName
        val previousEventName = subscribedEventName
        val previousPrivateChannel = subscribedPrivateChannel

        loadConfig()

        val nextChannelName = plugin.config.getString("supabase.realtime.channel", "deploy:resourcepacks")
        val nextEventName = plugin.config.getString("supabase.realtime.event", "resourcepack_deployed")
        val nextPrivateChannel = plugin.config.getBoolean("supabase.realtime.private", true)

        val requiresReconnect =
            client == null ||
            previousUrl != this.url ||
            previousKey != this.key ||
            previousChannelName != nextChannelName ||
            previousEventName != nextEventName ||
            previousPrivateChannel != nextPrivateChannel

        if (requiresReconnect) {
            createClient()
        }

        this.resourcePacksManager.reload()

        if (requiresReconnect) {
            startRealtimeSubscription()
        }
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

    private fun startRealtimeSubscription() {
        val supabaseClient = this.client ?: return
        val enabled = plugin.config.getBoolean("supabase.realtime.enabled", true)
        if (!enabled) {
            realtimeJob?.cancel()
            subscribedChannelName = null
            subscribedEventName = null
            subscribedPrivateChannel = null
            return
        }

        val channelName = plugin.config.getString("supabase.realtime.channel", "deploy:resourcepacks")
        val eventName = plugin.config.getString("supabase.realtime.event", "resourcepack_deployed")
        val privateChannel = plugin.config.getBoolean("supabase.realtime.private", true)
        realtimeJob?.cancel()
        subscribedChannelName = channelName
        subscribedEventName = eventName
        subscribedPrivateChannel = privateChannel
        realtimeJob = realtimeScope.launch {
            runCatching {
                val channel = supabaseClient.channel(channelName) {
                    isPrivate = privateChannel
                    broadcast {
                        acknowledgeBroadcasts = false
                        receiveOwnBroadcasts = false
                    }
                }
                channel.subscribe(blockUntilSubscribed = true)
                plugin.logger.info("Subscribed to Supabase realtime channel '{}' event '{}' (private={}).", channelName, eventName, privateChannel)
                channel.broadcastFlow<JsonObject>(eventName).collectLatest { data ->
                    handleRealtimeDeploymentEvent(data)
                }
            }.onFailure {
                if (it is CancellationException) {
                    plugin.log("Supabase realtime listener cancelled for channel '%s' event '%s'.", channelName, eventName)
                } else {
                    plugin.logger.error("Failed to subscribe to Supabase realtime channel '{}' event '{}': {}", channelName, eventName, it.message)
                }
            }
        }
    }

    private fun handleRealtimeDeploymentEvent(data: JsonObject) {
        runCatching {
            val packId = data["pack_id"]?.jsonPrimitive?.content ?: return
            val branch = data["branch"]?.jsonPrimitive?.content

            if (!resourcePacksManager.hasPack(packId)) {
                plugin.log("Ignoring realtime deployment for pack_id %s (not applicable to this network).", packId)
                return
            }

            plugin.logger.info("Supabase deployment event received for pack_id={} branch={}", packId, branch ?: resourcePacksManager.getDefaultBranch())
            queueReloadAndSend()
        }.onFailure {
            plugin.logger.error("Failed to process Supabase deployment event payload: {}", it.message)
        }
    }

    private fun queueReloadAndSend() {
        if (!reloadQueued.compareAndSet(false, true)) {
            return
        }

        val delayTicks = plugin.config.getLong("supabase.realtime.reload-delay-ticks", 20L)
        plugin.scheduler.executeDelayed({
            try {
                resourcePacksManager.reloadSync()
                plugin.loadResourcePacks(null)
                if (plugin.config.getBoolean("supabase.realtime.send-to-online-players", true)) {
                    for (player in plugin.server.allPlayers) {
                        player.currentServer.ifPresent { serverConnection ->
                            plugin.packHandler.setPack(player, serverConnection)
                        }
                    }
                }
            } finally {
                reloadQueued.set(false)
            }
        }, delayTicks)
    }
}
