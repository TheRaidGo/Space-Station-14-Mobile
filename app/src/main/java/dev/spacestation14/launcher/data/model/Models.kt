package dev.spacestation14.launcher.data.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class HubServerListEntry(
    val address: String,
    val statusData: ServerStatus = ServerStatus(),
    val inferredTags: List<String> = emptyList()
)

@Serializable
data class ServerStatus(
    val name: String? = null,
    val players: Int = 0,
    @SerialName("soft_max_players") val softMaxPlayers: Int = 0,
    @SerialName("round_start_time") val roundStartTime: String? = null,
    @SerialName("run_level") val runLevel: Int = 0,
    val tags: List<String>? = null,
    val map: String? = null,
    val preset: String? = null,
    @SerialName("panic_bunker") val panicBunker: Boolean = false,
    val queue: Int? = null,
    @SerialName("round_id") val roundId: Int? = null
)

@Serializable
data class ServerInfo(
    @SerialName("connect_address") val connectAddress: String? = null,
    val build: ServerBuildInfo? = null,
    val auth: ServerAuth? = null,
    val desc: String? = null,
    val links: List<ServerInfoLink>? = null
)

@Serializable
data class ServerBuildInfo(
    @SerialName("download_url") val downloadUrl: String? = null,
    @SerialName("manifest_url") val manifestUrl: String? = null,
    @SerialName("manifest_download_url") val manifestDownloadUrl: String? = null,
    @SerialName("engine_version") val engineVersion: String? = null,
    val version: String? = null,
    @SerialName("fork_id") val forkId: String? = null,
    val hash: String? = null,
    @SerialName("manifest_hash") val manifestHash: String? = null,
    val acz: Boolean = false
)

object ServerAuthModeSerializer : KSerializer<String> {
    override val descriptor = PrimitiveSerialDescriptor("ServerAuthMode", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String {
        val json = decoder as? JsonDecoder ?: return decoder.decodeString()
        val primitive = json.decodeJsonElement().jsonPrimitive
        if (primitive.isString) return primitive.content
        return when (primitive.content) {
            "0" -> ServerAuth.MODE_OPTIONAL
            "1" -> ServerAuth.MODE_REQUIRED
            "2" -> ServerAuth.MODE_DISABLED
            else -> primitive.content
        }
    }

    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
}

@Serializable
data class ServerAuth(
    @Serializable(with = ServerAuthModeSerializer::class) val mode: String = MODE_OPTIONAL,
    @SerialName("public_key") val publicKey: String? = null
) {
    companion object {
        const val MODE_OPTIONAL = "Optional"
        const val MODE_REQUIRED = "Required"
        const val MODE_DISABLED = "Disabled"
    }
}

@Serializable
data class ServerInfoLink(
    val name: String,
    val icon: String? = null,
    val url: String
)

@Serializable
data class AuthRequest(
    val username: String? = null,
    val userId: String? = null,
    val password: String,
    val tfaCode: String? = null
)

@Serializable
data class AuthResponse(
    val token: String,
    val username: String,
    val userId: String,
    val expireTime: String
)

@Serializable
data class AuthDenyResponse(
    val errors: List<String> = emptyList(),
    val code: String = "None"
)

@Serializable
data class RegisterRequest(
    val username: String,
    val email: String,
    val password: String
)

@Serializable
data class RegisterResponse(
    val status: String? = null,
    val errors: List<String>? = null
)

@Serializable
data class RefreshRequest(val token: String)

@Serializable
data class RefreshResponse(
    val expireTime: String,
    val newToken: String
)

@Serializable
data class LogoutRequest(val token: String)

@Serializable
data class StoredAccount(
    val token: String,
    val username: String,
    val userId: String,
    val expireTime: String
)

@Serializable
data class RobustVersionInfo(
    val insecure: Boolean = false,
    val redirect: String? = null,
    val platforms: Map<String, RobustBuildInfo> = emptyMap()
)

@Serializable
data class RobustBuildInfo(
    val url: String,
    val sha256: String,
    val sig: String? = null
)

data class ResolvedBuild(
    val version: String,
    val platform: String,
    val url: String,
    val sha256: String,
    val insecure: Boolean
)

data class NewsItem(
    val title: String,
    val link: String,
    val published: String? = null,
    val summary: String? = null
)

sealed interface AuthResult {
    data class Success(val account: StoredAccount) : AuthResult
    data class Failure(val errors: List<String>, val code: String) : AuthResult
}

fun ServerStatus.region(): String? =
    tags?.firstOrNull { it.startsWith("region:", ignoreCase = true) }?.substringAfter(':')

fun ServerStatus.languages(): List<String> =
    tags.orEmpty().filter { it.startsWith("lang:", ignoreCase = true) }.map { it.substringAfter(':') }

fun ServerStatus.rolePlayLevel(): String? =
    tags?.firstOrNull { it.startsWith("rp:", ignoreCase = true) }?.substringAfter(':')

fun ServerStatus.isWhitelisted(): Boolean =
    tags.orEmpty().any { it.equals("whitelist", ignoreCase = true) }

fun ServerStatus.isEighteenPlus(): Boolean =
    tags.orEmpty().any { it == "18+" }

fun ServerStatus.displayName(): String = name?.takeIf { it.isNotBlank() } ?: "Unnamed server"

/**
 * Keeps saved favorite metadata (especially the server name) when the live hub entry is missing
 * those fields, so an offline favorite never falls back to its raw address.
 */
fun HubServerListEntry.mergeFavoriteMetadata(saved: HubServerListEntry?): HubServerListEntry {
    if (saved == null || saved.address != address) return this
    val savedStatus = saved.statusData
    val mergedStatus = statusData.copy(
        name = statusData.name?.takeIf { it.isNotBlank() } ?: savedStatus.name,
        map = statusData.map?.takeIf { it.isNotBlank() } ?: savedStatus.map,
        tags = statusData.tags?.takeIf { it.isNotEmpty() } ?: savedStatus.tags
    )
    return copy(
        statusData = mergedStatus,
        inferredTags = if (inferredTags.isEmpty()) saved.inferredTags else inferredTags
    )
}

/** Hub status tags plus tags inferred by the hub, without duplicates. */
fun HubServerListEntry.allTags(): List<String> =
    (statusData.tags.orEmpty() + inferredTags).distinctBy { it.lowercase() }

fun HubServerListEntry.filterLanguages(): List<String> =
    allTags().filter { it.startsWith("lang:", ignoreCase = true) }
        .map { it.substringAfter(':').substringBefore('-').lowercase() }
        .distinct()

fun HubServerListEntry.filterRegions(): List<String> =
    allTags().filter { it.startsWith("region:", ignoreCase = true) }
        .map { it.substringAfter(':').lowercase() }
        .distinct()

fun HubServerListEntry.filterRolePlayLevels(): List<String> =
    allTags().filter { it.startsWith("rp:", ignoreCase = true) }
        .map { it.substringAfter(':').lowercase() }
        .distinct()

fun HubServerListEntry.filterIsWhitelisted(): Boolean =
    allTags().any { it.equals("whitelist", ignoreCase = true) }

fun HubServerListEntry.filterIsEighteenPlus(): Boolean =
    allTags().any { it == "18+" }