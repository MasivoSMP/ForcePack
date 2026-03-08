package dev.vegui

import dev.vegui.serializers.UUIDSerializer
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
class ResourcePack (
    @Serializable(UUIDSerializer::class)
    val id: UUID,
    val slug: String,
    val name: String,
    val description: String?,
    val network: String?,
    val created_at: String
)
