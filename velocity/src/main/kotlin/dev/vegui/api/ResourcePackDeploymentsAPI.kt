package dev.vegui.api

import dev.vegui.ResourcePackDeploy
import dev.vegui.SupabaseConnection
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.runBlocking
import java.util.UUID

class ResourcePackDeploymentsAPI(
    private val conn: SupabaseConnection
) {

    suspend fun getLatestRPDeployment(
        id: UUID,
        branch: String? = null
    ): ResourcePackDeploy? {
        if(this.conn.client == null) {
            throw Exception("Supabase client is not initialized")
        }

        this.conn.plugin.logger.info("Getting latest deployment for id $id (branch: $branch)")

        val rp = this.conn.client!!
            .from("resource_pack_deployments")
            .select(
                columns = Columns.ALL
            ) {
                filter {
                    ResourcePackDeploy::is_source eq true
                    ResourcePackDeploy::pack_id eq id
                    if (branch != null) {
                        ResourcePackDeploy::branch eq branch
                    }
                }
                order(column = "created_at", Order.DESCENDING)
                limit(1)
            }
            .decodeSingleOrNull<ResourcePackDeploy>();

        return rp;
    }

    fun getLatestDeploymentSync(
        id: UUID,
        branch: String? = null
    ): ResourcePackDeploy? {
        return runBlocking {
            getLatestRPDeployment(id, branch)
        }
    }

    suspend fun getDeploymentById(
        id: Int
    ): ResourcePackDeploy? {
        if(this.conn.client == null) {
            throw Exception("Supabase client is not initialized")
        }

        val rp = this.conn.client!!
            .from("resource_pack_deployments")
            .select(
                columns = Columns.ALL
            ) {
                filter {
                    ResourcePackDeploy::id eq id
                }
                limit(1)
            }
            .decodeSingleOrNull<ResourcePackDeploy>();

        return rp;
    }

    fun getDeploymentByIdSync(
        id: Int
    ): ResourcePackDeploy? {
        return runBlocking {
            getDeploymentById(id)
        }
    }

}
