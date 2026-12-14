package dev.spacestation14.launcher.data.repo

import dev.spacestation14.launcher.data.api.HubApi
import dev.spacestation14.launcher.data.model.HubServerListEntry
import dev.spacestation14.launcher.data.model.ServerInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ServerRepository(private val hubApi: HubApi) {

    private val _servers = MutableStateFlow<List<HubServerListEntry>>(emptyList())
    val servers: StateFlow<List<HubServerListEntry>> = _servers.asStateFlow()

    suspend fun refresh(hubUrl: String): Result<Unit> = runCatching {
        val list = hubApi.getServers(hubUrl)
        _servers.value = list.sortedByDescending { it.statusData.players }
    }

    suspend fun serverInfo(hubUrl: String, address: String): ServerInfo =
        hubApi.getServerInfo(hubUrl, address)

    fun find(address: String): HubServerListEntry? =
        _servers.value.firstOrNull { it.address == address }
}