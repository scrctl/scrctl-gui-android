package org.scrctl.android.gui.data

import androidx.core.content.edit
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import org.scrctl.android.gui.BuildConfig

/**
 * Saved servers, persisted in app-private storage. The JSON payload is encrypted
 * with an AES/GCM key held by Android Keystore so credentials are not written in
 * plaintext.
 */
class ConnectionStore(
    context: Context,
    initial: List<Connection>? = null,
) {
    private val file = AtomicFile(File(context.applicationContext.filesDir, "connections.enc"))
    private val pairings = SunshinePairings(context.applicationContext.noBackupFilesDir, ::encrypt, ::decrypt)
    private val usernames by lazy {
        context.applicationContext.getSharedPreferences("recent-users", Context.MODE_PRIVATE)
    }

    private fun recentUsers(key: String): List<String> = runCatching {
        val encoded = usernames.getString(key, null) ?: return emptyList()
        val bytes = android.util.Base64.decode(encoded, android.util.Base64.NO_WRAP)
        val names = JSONArray(String(decrypt(bytes), Charsets.UTF_8))
        List(names.length()) { names.getString(it) }
    }.getOrDefault(emptyList())

    private val legacyKeys = listOf(ConnectionProtocol.Vnc, ConnectionProtocol.MacHighPerformance,
        ConnectionProtocol.Proxmox).map { it.name }

    private fun globalHistory(): List<String> = if (usernames.contains("global")) recentUsers("global")
        else legacyKeys.flatMap { recentUsers(it) }.distinct()

    internal fun usernameChoices(protocol: ConnectionProtocol, host: String): List<String> =
        rankedUsernames(globalHistory(), connections.value, recentUsers("hidden").toSet(), protocol, host)

    private fun encodeUsers(names: List<String>): String {
        val encrypted = encrypt(JSONArray(names).toString().toByteArray(Charsets.UTF_8))
        return android.util.Base64.encodeToString(encrypted, android.util.Base64.NO_WRAP)
    }

    @Synchronized
    private fun updateHistory(name: String, remove: Boolean) {
        runCatching {
            val recent = globalHistory().filterNot { it == name }
            val hidden = recentUsers("hidden").filterNot { it == name }
            usernames.edit {
                putString("global", encodeUsers((if (remove) recent else listOf(name) + recent).take(30)))
                putString("hidden", encodeUsers(if (remove) hidden + name else hidden))
                legacyKeys.forEach { remove(it) }
            }
        }.onFailure { Log.w(TAG, "Could not update recent usernames") }
    }

    internal fun forgetUsername(name: String) = updateHistory(name, true)

    internal fun rememberUsername(protocol: ConnectionProtocol, value: String) {
        val name = value.trim()
        if (name.isEmpty() || name.length > 256 || name.any { it.isISOControl() } ||
            protocol == ConnectionProtocol.SpiceTls || protocol == ConnectionProtocol.Sunshine ||
            protocol == ConnectionProtocol.Unsupported) return
        updateHistory(name, false)
    }

    private val loaded = if (initial == null) load() else null
    private val _connections = MutableStateFlow(
        initial ?: loaded?.connections ?: if (BuildConfig.DEBUG) sampleConnections() else emptyList(),
    )
    val connections: StateFlow<List<Connection>> = _connections.asStateFlow()
    internal val previews = ConnectionPreviewStore(
        File(context.applicationContext.noBackupFilesDir, "connection-previews"),
        initiallyEnabled = SettingsStore(context).load().showSessionPreviews,
        isSaved = { find(it) != null },
    )

    private val _tunnels = MutableStateFlow(loaded?.tunnels.orEmpty())
    internal val tunnels = _tunnels.asStateFlow()

    @Synchronized
    internal fun saveTunnel(tunnel: NetworkTunnel): Boolean {
        val current = _tunnels.value
        if (current.any { it.id != tunnel.id && it.name.equals(tunnel.name, ignoreCase = true) }) return false
        if (_connections.value.any { it.tunnelId == tunnel.id && !it.protocol.accepts(tunnel.kind) }) return false
        val next = (current.filterNot { it.id == tunnel.id } + tunnel).sortedBy { it.name.lowercase() }
        val cards = _connections.value.map {
            if (it.isHp && it.tunnelId == tunnel.id && it.hpTunnelRevision != tunnel.revision)
                it.copy(hpPassword = "", hpTunnelRevision = tunnel.revision)
            else it
        }
        if (!persist(cards, tunnels = next)) return false
        _connections.value = cards
        _tunnels.value = next
        return true
    }

    @Synchronized
    internal fun deleteTunnel(tunnel: NetworkTunnel): Boolean {
        if (_connections.value.any { it.tunnelId == tunnel.id } || tunnel !in _tunnels.value) return false
        val next = _tunnels.value - tunnel
        if (!persist(tunnels = next)) return false
        _tunnels.value = next
        return true
    }

    private var cursorModes = loaded?.cursorModes.orEmpty()

    private val _groups = MutableStateFlow(loaded?.groups.orEmpty())
    val groups: StateFlow<List<ConnectionGroup>> = _groups.asStateFlow()

    init {
        if (initial == null && !file.baseFile.exists()) {
            persist()
        }
    }

    fun find(id: String): Connection? = _connections.value.firstOrNull { it.id == id }

    fun findGroup(id: String): ConnectionGroup? = _groups.value.firstOrNull { it.id == id }

    @Synchronized
    fun save(connection: Connection) {
        val previousEndpoint = find(connection.id)?.sunshineEndpoint
        _connections.update { current ->
            val index = current.indexOfFirst { it.id == connection.id }
            if (index == -1) {
                current + connection
            } else {
                current.toMutableList().also {
                    it[index] = connection.copy(preferredDisplayId = current[index].preferredDisplayId)
                }
            }
        }
        if (persist()) removeUnusedPairing(previousEndpoint)
    }

    @Synchronized
    fun deleteConnection(id: String): Boolean {
        val current = _connections.value
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return true
        if (!persist(next)) return false
        _connections.value = next
        removeUnusedPairing(current.firstOrNull { it.id == id }?.sunshineEndpoint)
        previews.delete(id)
        return true
    }

    private fun removeUnusedPairing(endpoint: String?) {
        if (endpoint != null && connections.value.none { it.sunshineEndpoint == endpoint }) {
            pairings.delete(endpoint)
        }
    }

    @Synchronized
    internal fun sunshinePairing(source: Connection): SunshinePairings.Snapshot {
        val endpoint = checkNotNull(source.sunshineEndpoint)
        check(find(source.id)?.sunshineEndpoint == endpoint)
        return pairings.read(endpoint)
    }

    @Synchronized
    internal fun saveSunshinePairing(
        source: Connection,
        previous: SunshinePairings.Snapshot,
        identity: ByteArray,
    ): Boolean {
        val endpoint = source.sunshineEndpoint ?: return false
        if (find(source.id)?.sunshineEndpoint != endpoint) return false
        return pairings.save(endpoint, previous, identity)
    }

    @Synchronized
    internal fun saveProxmoxLogin(source: Connection, secret: String, revision: String?): Boolean {
        val current = find(source.id) ?: return false
        if (!source.isProxmox || !current.sameEndpoint(source) ||
            current.proxmoxPassword != source.proxmoxPassword ||
            (source.tunnelId != null && _tunnels.value.none {
                it.id == source.tunnelId && it.revision == revision
            })) return false
        val next = _connections.value.map {
            if (it.id == source.id) it.copy(proxmoxPassword = secret) else it
        }
        if (!persist(next)) return false
        _connections.value = next
        return true
    }

    @Synchronized
    fun rememberLogin(source: Connection): Boolean {
        if (source.isProxmox || source.isSunshine) return false
        val current = find(source.id) ?: _connections.value.matchingEndpoint(source) ?: source
        if (!current.sameEndpoint(source)) return false
        val updated = if (source.isHp) {
            if (find(source.id) == null || current.id != source.id ||
                (source.tunnelId != null && _tunnels.value.none {
                    it.id == source.tunnelId && it.revision == source.hpTunnelRevision
                })) return false
            current.copy(hpPassword = source.hpPassword)
        } else current.copy(username = source.username, vncPassword = source.vncPassword)
        val next = _connections.value.toMutableList()
        val index = next.indexOfFirst { it.id == current.id }
        if (index >= 0) next[index] = updated else next.add(updated)
        if (!persist(next)) return false
        _connections.value = next
        return true
    }

    fun markConnected(id: String, at: Long = System.currentTimeMillis()) {
        updateConnection(id) { it.copy(lastConnectedAt = at) }
    }

    fun rememberObserveMode(id: String, observing: Boolean) {
        updateConnection(id) { it.copy(startInObserveMode = observing) }
    }

    fun setQuality(id: String, quality: QualityPreset) {
        updateConnection(id) { it.copy(quality = quality) }
    }

    fun setFrameUpdatePolicy(id: String, policy: FrameUpdatePolicy) {
        updateConnection(id) { it.copy(frameUpdatePolicy = policy) }
    }

    @Synchronized
    fun cursorMode(connection: Connection): SessionPointerMode =
        cursorModes[connection.cursorModeKey()] ?: SessionPointerMode.Hybrid

    @Synchronized
    fun setCursorMode(connection: Connection, mode: SessionPointerMode) {
        val key = connection.cursorModeKey()
        if (cursorModes[key] == mode) return
        val previous = cursorModes
        cursorModes = previous + (key to mode)
        if (!persist()) cursorModes = previous
    }

    private fun Connection.cursorModeKey(): String =
        if (isSunshine) "sunshine:$sunshineEndpoint"
        else if (isProxmox) "pve:$id" else (if (isSpice) "spice+tls:" else "") + "${host.trim().removeSuffix(".").lowercase()}:$port"

    fun setPreferredDisplay(id: String, displayId: Int?) {
        updateConnection(id) { connection ->
            if (connection.rememberSelectedDisplay) {
                connection.copy(preferredDisplayId = displayId)
            } else {
                connection
            }
        }
    }

    @Synchronized
    private fun updateConnection(id: String, transform: (Connection) -> Connection) {
        val previous = _connections.getAndUpdate { current ->
            current.map { if (it.id == id) transform(it) else it }
        }
        if (previous != _connections.value) persist()
    }

    @Synchronized
    fun addGroup(name: String): ConnectionGroup {
        val group = ConnectionGroup(name = name.trim().ifEmpty { DEFAULT_GROUP_NAME })
        _groups.update { it + group }
        persist()
        return group
    }

    @Synchronized
    fun renameGroup(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        _groups.update { groups ->
            groups.map { if (it.id == id) it.copy(name = trimmed) else it }
        }
        persist()
    }

    /** Removes a folder; its connections stay in the library without a group. */
    @Synchronized
    fun deleteGroup(id: String) {
        _groups.update { groups -> groups.filterNot { it.id == id } }
        _connections.update { connections ->
            connections.map {
                if (it.groupId == id) it.copy(groupId = null) else it
            }
        }
        persist()
    }

    /** Moves a connection past its neighbour in the supplied manual order. */
    @Synchronized
    fun moveConnection(id: String, offset: Int, orderedIds: List<String>) {
        val index = orderedIds.indexOf(id)
        val neighbourIndex = index + offset
        if (index < 0 || neighbourIndex !in orderedIds.indices) return
        val neighbourId = orderedIds[neighbourIndex]
        _connections.update { current ->
            val from = current.indexOfFirst { it.id == id }
            val to = current.indexOfFirst { it.id == neighbourId }
            if (from < 0 || to < 0) return@update current
            current.toMutableList().also { list ->
                val moved = list[from]
                list[from] = list[to]
                list[to] = moved
            }
        }
        persist()
    }

    private fun load(): StoredLibrary? = try {
        decode(String(decrypt(file.readFully()), Charsets.UTF_8))
    } catch (_: FileNotFoundException) {
        null
    } catch (error: Exception) {
        Log.e(TAG, "Unable to read saved connections", error)
        null
    }

    private fun persist(
        connections: List<Connection> = _connections.value,
        tunnels: List<NetworkTunnel> = _tunnels.value,
    ): Boolean = runCatching {
        val payload = encrypt(encode(connections, _groups.value, tunnels).toByteArray(Charsets.UTF_8))
        val stream = file.startWrite()
        try {
            stream.write(payload)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }.onFailure { error -> Log.e(TAG, "Unable to save connections", error) }.isSuccess

    private fun encode(
        connections: List<Connection>,
        groups: List<ConnectionGroup>,
        tunnels: List<NetworkTunnel>,
    ): String {
        val array = JSONArray()
        connections.forEach { connection ->
            val item = JSONObject()
                .put("id", connection.id)
                .put("name", connection.name)
                .put("host", connection.host)
                .put("protocol", connection.protocol.storedName)
                .put("port", connection.port)
                .put("username", connection.username)
                .put("quality", connection.quality.name)
                .put("frameUpdatePolicy", connection.frameUpdatePolicy.name)
                .put("zoomEnabled", connection.zoomEnabled)
                .put("remoteScalePercent", connection.remoteScalePercent)
                .put("keepScreenAwake", connection.keepScreenAwake)
                .put("sharedClipboard", connection.sharedClipboard)
                .put("startInObserveMode", connection.startInObserveMode)
                .put("platform", connection.platform.name)
                .put("disconnectAction", connection.disconnectAction.name)
                .put("rememberSelectedDisplay", connection.rememberSelectedDisplay)
            item.putProtocolFields(connection)
            connection.preferredDisplayId?.let { item.put("preferredDisplayId", it) }
            connection.accent?.let { item.put("accent", it.name) }
            connection.wireGuardConfig?.let { item.put("wireGuardConfig", it) }
            connection.openVpnConfig?.let { item.put("openVpnConfig", it) }
            connection.ssh?.let { item.put("ssh", it.encode()) }
            connection.tunnelId?.let { item.put("tunnelId", it) }
            connection.lastConnectedAt?.let { item.put("lastConnectedAt", it) }
            connection.groupId?.let { item.put("groupId", it) }
            array.put(item)
        }
        val groupArray = JSONArray()
        groups.forEach { group ->
            groupArray.put(
                JSONObject()
                    .put("id", group.id)
                    .put("name", group.name),
            )
        }
        return JSONObject()
            .put("version", 3)
            .put("tunnels", JSONArray(tunnels.map { it.encode() }))
            .put("connections", array)
            .put("groups", groupArray)
            .put("cursorModes", JSONObject(cursorModes.mapValues { it.value.name }))
            .toString()
    }

    private fun decode(text: String): StoredLibrary {
        val root = JSONObject(text)
        val array = root.getJSONArray("connections")
        val connections = buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val ssh = item.optJSONObject("ssh")?.toSshCredentials()
                val protocol = ConnectionProtocol.fromStored(item.optString("protocol"))
                add(
                    Connection(
                        id = item.getString("id"),
                        name = item.getString("name"),
                        accent = ConnectionAccent.entries.firstOrNull {
                            it.name == item.optString("accent")
                        },
                        host = item.getString("host"),
                        protocol = protocol,
                        spiceCaPem = item.optString("spiceCaPem").takeIf { protocol == ConnectionProtocol.SpiceTls && it.isNotBlank() },
                        proxmoxVmId = item.optInt("proxmoxVmId").takeIf { protocol == ConnectionProtocol.Proxmox && it > 0 },
                        proxmoxFingerprint = item.optString("proxmoxFingerprint").takeIf { protocol == ConnectionProtocol.Proxmox && it.isNotBlank() },
                        port = item.optInt("port", when (protocol) {
                            ConnectionProtocol.Proxmox -> Connection.DEFAULT_PROXMOX_PORT
                            ConnectionProtocol.SpiceTls -> Connection.DEFAULT_SPICE_TLS_PORT
                            ConnectionProtocol.Sunshine -> Connection.DEFAULT_SUNSHINE_PORT
                            else -> Connection.DEFAULT_VNC_PORT
                        }),
                        username = if (protocol == ConnectionProtocol.Sunshine) "" else item.optString("username"),
                        sunshineProfile = SunshineProfile.entries.firstOrNull {
                            it.name == item.optString("sunshineProfile")
                        } ?: SunshineProfile.FullHd,
                        sunshineAudio = item.optBoolean("sunshineAudio", true),
                        sunshineHevc = item.optBoolean("sunshineHevc", false),
                        hpBandwidth = item.optInt("hpBandwidth", 0).takeIf { it in 0..2 || it in 1000..60000 } ?: 0,
                        hpSize = item.optString("hpSize").takeIf { HpDisplay.parse(it) != null } ?: "1080p",
                        hpPassword = if (protocol == ConnectionProtocol.MacHighPerformance) item.optString("hpPassword") else "",
                        hpTunnelRevision = item.optString("hpTunnelRevision").takeIf { it.isNotBlank() && protocol == ConnectionProtocol.MacHighPerformance },
                        vncPassword = if (protocol == ConnectionProtocol.Vnc || protocol == ConnectionProtocol.SpiceTls)
                            item.optString("vncPassword") else "",
                        wireGuardConfig = item.optString("wireGuardConfig").takeIf { it.isNotBlank() },
                        openVpnConfig = item.optString("openVpnConfig").takeIf { it.isNotBlank() },
                        quality = QualityPreset.fromStored(item.optString("quality")),
                        frameUpdatePolicy = FrameUpdatePolicy.fromStored(item.optString("frameUpdatePolicy")),
                        disconnectAction = DisconnectAction.fromStored(item.optString("disconnectAction")),
                        platform = RemotePlatform.entries.firstOrNull { it.name == item.optString("platform") }
                            ?: RemotePlatform.Other,
                        zoomEnabled = item.optBoolean("zoomEnabled", true),
                        remoteScalePercent = item.optInt("remoteScalePercent", 100),
                        keepScreenAwake = item.optBoolean("keepScreenAwake", false),
                        startInObserveMode = item.optBoolean("startInObserveMode", false),
                        rememberSelectedDisplay = item.optBoolean("rememberSelectedDisplay", true),
                        preferredDisplayId = item.opt("preferredDisplayId") as? Int,
                        // Legacy connections never granted automatic reads of local text.
                        sharedClipboard = protocol != ConnectionProtocol.Sunshine && item.optBoolean("sharedClipboard", false),
                        ssh = ssh,
                        tunnelId = if (item.has("tunnelId")) item.getString("tunnelId") else null,
                        proxmoxPassword = if (protocol == ConnectionProtocol.Proxmox) item.optString("proxmoxPassword") else "",
                        lastConnectedAt = if (item.has("lastConnectedAt") && !item.isNull("lastConnectedAt")) {
                            item.getLong("lastConnectedAt")
                        } else {
                            null
                        },
                        groupId = item.optString("groupId").takeIf { it.isNotBlank() },
                    ),
                )
            }
        }
        val groupsArray = root.optJSONArray("groups")
        val groups = buildList {
            if (groupsArray != null) {
                for (index in 0 until groupsArray.length()) {
                    val item = groupsArray.getJSONObject(index)
                    add(
                        ConnectionGroup(
                            id = item.getString("id"),
                            name = item.getString("name"),
                        ),
                    )
                }
            }
        }
        val modes = root.optJSONObject("cursorModes")
        val cursorModes = buildMap {
            if (modes != null) {
                for (key in modes.keys()) {
                    SessionPointerMode.entries.firstOrNull { it.name == modes.optString(key) }
                        ?.let { put(key, it) }
                }
            }
        }
        val tunnelItems = root.optJSONArray("tunnels") ?: JSONArray()
        val tunnels = List(tunnelItems.length()) { NetworkTunnel.decode(tunnelItems.getJSONObject(it)) }
        return StoredLibrary(tunnels = tunnels, connections = connections, groups = groups, cursorModes = cursorModes)
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: ByteArray, associatedData: ByteArray? = null): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        associatedData?.let { cipher.updateAAD(it) }
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(plain)
    }

    private fun decrypt(payload: ByteArray, associatedData: ByteArray? = null): ByteArray {
        require(payload.isNotEmpty()) { "empty payload" }
        val ivLength = payload[0].toInt() and 0xFF
        val ivEnd = 1 + ivLength
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(128, payload.copyOfRange(1, ivEnd)),
        )
        associatedData?.let { cipher.updateAAD(it) }
        return cipher.doFinal(payload.copyOfRange(ivEnd, payload.size))
    }

    private data class StoredLibrary(
        val tunnels: List<NetworkTunnel>,
        val connections: List<Connection>,
        val groups: List<ConnectionGroup>,
        val cursorModes: Map<String, SessionPointerMode>,
    )

    companion object {
        @Volatile private var sharedInstance: ConnectionStore? = null

        fun shared(context: Context): ConnectionStore = sharedInstance ?: synchronized(this) {
            sharedInstance ?: ConnectionStore(context.applicationContext).also { sharedInstance = it }
        }

        private const val TAG = "ConnectionStore"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "openscreens.connections"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val DEFAULT_GROUP_NAME = "Group"
    }
}

private fun sampleConnections(now: Long = System.currentTimeMillis()): List<Connection> {
    val hour = 60L * 60L * 1000L
    return listOf(
        Connection(
            id = "sample-studio",
            name = "Studio Mac",
            host = "192.168.1.24",
            port = 5900,
            lastConnectedAt = now - 2 * hour,
        ),
        Connection(
            id = "sample-loft",
            name = "Loft Server",
            host = "loft.local",
            port = 5901,
            ssh = SshCredentials(username = "ops"),
            lastConnectedAt = now - 3 * 24 * hour,
        ),
    )
}

/** PVE accounts and console tickets never use the saved VNC/SPICE secret field. */
internal fun JSONObject.putProtocolFields(connection: Connection) {
    if (connection.isSunshine) {
        put("sunshineProfile", connection.sunshineProfile.name)
        put("sunshineAudio", connection.sunshineAudio)
        put("sunshineHevc", connection.sunshineHevc)
    } else if (connection.isHp) {
        put("hpBandwidth", connection.hpBandwidth)
        put("hpSize", connection.hpSize)
        connection.hpTunnelRevision?.let { put("hpTunnelRevision", it) }
        connection.hpPassword.takeIf(String::isNotEmpty)?.let { put("hpPassword", it) }
    } else if (connection.isProxmox) {
        connection.proxmoxPassword.takeIf(String::isNotEmpty)?.let { put("proxmoxPassword", it) }
        connection.proxmoxVmId?.let { put("proxmoxVmId", it) }
        connection.proxmoxFingerprint?.let { put("proxmoxFingerprint", it) }
    } else {
        put("vncPassword", connection.vncPassword)
        if (connection.isSpice) connection.spiceCaPem?.let { put("spiceCaPem", it) }
    }
}

internal fun rankedUsernames(recent: List<String>, saved: List<Connection>, hidden: Set<String>,
    protocol: ConnectionProtocol, host: String): List<String> {
    val sameHost = saved.filter { host.isNotBlank() && it.host.equals(host.trim(), true) }.map { it.username.trim() }.toSet()
    val sameKind = saved.filter { it.protocol == protocol }.map { it.username.trim() }.toSet()
    return (recent + saved.map { it.username.trim() }).filter { it.isNotBlank() && it !in hidden }
        .distinct().sortedBy { when (it) {
            in sameHost -> 0
            in sameKind -> 1
            else -> 2
        } }
}
