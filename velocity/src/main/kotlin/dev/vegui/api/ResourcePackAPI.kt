package dev.vegui.api

import dev.vegui.ResourcePack
import dev.vegui.SupabaseConnection
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.coroutines.runBlocking

class ResourcePackAPI(
    private val conn: SupabaseConnection
) {

    suspend fun getResourcePacks(): List<ResourcePack> {

        if(this.conn.client == null) {
            throw Exception("Supabase client is not initialized")
        }

        val rp = this.conn.client!!
            .from("resource_pack")
            .select(
                columns = Columns.ALL
            )
            .decodeList<ResourcePack>()

        return rp;

    }

    suspend fun getApplicableResourcePacks(network: String?): List<ResourcePack> {
        if(this.conn.client == null) {
            throw Exception("Supabase client is not initialized")
        }

        val rp = this.conn.client!!
            .from("resource_pack")
            .select(
                columns = Columns.ALL
            ) {
                filter {
                    or {
                        ResourcePack::network eq network
                        ResourcePack::network eq null
                    }
                }
            }
            .decodeList<ResourcePack>()

        return rp;

    }

    fun getApplicableResourcePacksSync(network: String?): List<ResourcePack> {
        return runBlocking {
            runCatching {
                getApplicableResourcePacks(network)
            }.getOrElse {
                it.printStackTrace()
                emptyList()
            }
        }
    }

    fun getResourcePacksSync(): List<ResourcePack> {
        return runBlocking {
            runCatching {
                getResourcePacks()
            }.getOrElse {
                it.printStackTrace()
                emptyList()
            }
        }
    }

}
