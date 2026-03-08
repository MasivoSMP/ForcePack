package dev.vegui

import dev.vegui.serializers.UUIDSerializer
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
class ResourcePackDeploy(
    val id: Int,
    val file_url: String,
    val file_hash: String,
    val is_source: Boolean,
    @Serializable(with = UUIDSerializer::class)
    val pack_id: UUID,
    val created_at: String,
    val branch: String
)