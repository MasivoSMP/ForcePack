package dev.vegui

import dev.vegui.serializers.UUIDSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.Serializer
import java.util.UUID

@Serializable
class ResourcePack (
    @Serializable(UUIDSerializer::class)
    val id: UUID,
    val name: String,
    val description: String?,

    val server: String?,
    val created_at:String
)