package app.pictureshow.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

interface TextPersistence {
    suspend fun read(): String?

    suspend fun write(value: String)

    /** Writes a snapshot that just completed a viewer sign-in (may commit the sign-in headers in the same edit). */
    suspend fun writeSignIn(value: String, headers: SignInHeaders?) = write(value)
}

@Serializable
data class AccountSnapshot(
    val accounts: List<Account> = emptyList(),
    val currentKey: String? = null,
    val recentSearches: Map<String, List<String>> = emptyMap(),
    val lastServer: Server? = null,
    val retiredDeviceAccounts: List<Account> = emptyList(),
    val deviceUpgradeRetryAfter: Map<String, Long> = emptyMap(),
    val homePreferences: Map<String, HomePreferences> = emptyMap(),
    val pendingHomePreferences: Set<String> = emptySet(),
    /** HOME-12: per viewer, when each next episode's show was last watched, so Home opens in order without waiting. */
    val showWatched: Map<String, Map<String, String>> = emptyMap()
) {
    val currentAccount: Account? get() = accounts.firstOrNull { it.key == currentKey }

    /**
     * AUTH-10: viewers whose private local state stays on this device (downloads, offline progress, music queue,
     * launcher rows and their dismissals). A card the viewer signed out of keeps only its identity and server, so it
     * owns none of that; a session the server ended (AUTH-12) still does.
     */
    val privateStateOwners: List<Account> get() = accounts.filterNot(Account::signedOut)

    /** The server used last: of whoever is signed in, else the one last signed out of ([lastServer] is only written then). */
    val serverAtHand: Server? get() = currentAccount?.server ?: lastServer
    val rememberedServers: List<Server> get() = (listOfNotNull(lastServer) + accounts.map { it.server }).distinctBy { it.id to it.url }
}

/**
 * What an entry for this server is called, against the others listed with it. Jellyfin's name is free text and defaults to
 * the machine's hostname, so two entries can share it, and one server added by several addresses always does. The address
 * then tells them apart. A server with no name is its address.
 */
fun serverLabel(server: Server, all: List<Server>): String {
    val name = server.name.trim()
    // A server left on its container's hostname is named like "3f9a1c0be472"; that id means nothing to a viewer.
    if (name.isEmpty() || isMachineName(name)) return server.url
    val repeats = all.distinctBy { it.id to it.url }.count { it.name.trim().equals(name, ignoreCase = true) } > 1
    return if (repeats) "$name · ${server.url}" else name
}

private val MACHINE_NAME =
    Regex("[0-9a-f]{12}|[0-9a-f]{32}|[0-9a-f]{64}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

/** A container id or GUID standing in for a server name. */
internal fun isMachineName(name: String): Boolean = MACHINE_NAME.matches(name.lowercase())

fun AccountSnapshot.serverLabel(server: Server): String = serverLabel(server, rememberedServers)

/**
 * SHELL-01: what a viewer reads for a server on profile and account screens, which never show an address (the address
 * lives in "About this server"). The server's own name when it has a real one; null when it has none (empty, or a
 * container id or GUID left as the name) and it is the only server, because one server needs no name. With other
 * servers beside it, a nameless server is called by its short host (first DNS label, keeping IPv4/IPv6/single-label
 * whole, or the full host only when another saved server shares that short host), and a name two servers share gets
 * its host added, so each entry still says which it is.
 */
fun serverDisplayName(server: Server, all: List<Server>): String? {
    val others = all.distinctBy { it.id }.filterNot { it.id == server.id }
    val name = server.name.trim()
    val named = name.isNotEmpty() && !isMachineName(name)
    fun hostLabel(): String {
        val full = serverHost(server.url)
        val short = shortServerHost(server.url)
        if (short.equals(full, ignoreCase = true)) return full
        val collides = others.any { shortServerHost(it.url).equals(short, ignoreCase = true) }
        return if (collides) full else short
    }
    if (!named) return if (others.isEmpty()) null else hostLabel()
    val shared = others.any { it.name.trim().equals(name, ignoreCase = true) }
    return if (shared) "$name · ${hostLabel()}" else name
}

fun AccountSnapshot.serverDisplayName(server: Server): String? = serverDisplayName(server, rememberedServers)

/** "https://media.example.com:8920/jellyfin" -> "media.example.com"; an address that isn't a URL comes back trimmed. */
fun serverHost(url: String): String {
    val rest = url.trim().substringAfter("://")
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
    val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    return host.ifEmpty { url.trim() }
}

/**
 * Short display host for viewer-facing surfaces: the first DNS label ("jellyfin.home.example.com" -> "jellyfin"),
 * while IPv4 addresses, IPv6 literals and single-label hosts stay whole.
 */
fun shortServerHost(url: String): String {
    val host = serverHost(url)
    if (host.startsWith("[") || host.contains(':')) return host
    if ('.' !in host) return host
    if (host.split('.').all { it.isNotEmpty() && it.all(Char::isDigit) }) return host
    return host.substringBefore('.').ifEmpty { host }
}

/** What the server page offers, in order: [used] before [found]. [start] counts through both; -1 is "Type an address". */
data class ServerChoices(val used: List<Server>, val found: List<DiscoveredServer>, val start: Int)

/**
 * AUTH-01: a server this device already knows stands once, under its own name and at the address it was used at: an answer
 * from the network can carry any id. The last server comes first to hand, else the first one used, else the first one found.
 */
fun serverChoices(remembered: List<Server>, last: Server?, discovered: List<DiscoveredServer>): ServerChoices {
    val found = discovered.filter { server -> remembered.none { it.id == server.id } }.distinctBy { it.id }
    val start = when {
        remembered.isNotEmpty() -> remembered.indexOfFirst { it.id == last?.id && it.url == last.url }.coerceAtLeast(0)
        found.isNotEmpty() -> 0
        else -> -1
    }
    return ServerChoices(remembered, found, start)
}

/**
 * AUTH-22: how a server found on the network is listed: its name and address, or its address alone, without the scheme and
 * port, when nobody named it (HOME-26). Two unnamed servers at one host keep their ports, so they can be told apart.
 */
fun discoveredServerLabel(server: DiscoveredServer, all: List<DiscoveredServer>): String {
    fun DiscoveredServer.unnamed() = name.isBlank() || isMachineName(name.trim())
    if (!server.unnamed()) return "${server.name.trim()} · ${server.address}"
    val host = serverHost(server.address)
    val shared = all.any { it.id != server.id && it.unnamed() && serverHost(it.address).equals(host, ignoreCase = true) }
    return if (shared) server.address.trim().substringAfter("://").trimEnd('/') else host
}

/** Writes commit before publishing state, so failed persistence never pretends a sign-in was saved. */
class AccountStore(private val persistence: TextPersistence) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val mutableSnapshots = MutableStateFlow(AccountSnapshot())
    val snapshots: StateFlow<AccountSnapshot> = mutableSnapshots.asStateFlow()
    private var loaded = false

    suspend fun load(): AccountSnapshot = mutex.withLock { loadLocked() }

    suspend fun remember(account: Account, headers: SignInHeaders? = null): Account? = mutex.withLock {
        require(headers == null || headers.matches(account.server.url))
        val before = loadLocked()
        val previous = before.accounts.firstOrNull { it.key == account.key }
        val next = before.copy(
            accounts = before.accounts.filterNot { it.key == account.key } + account,
            currentKey = account.key,
            retiredDeviceAccounts = (
                before.retiredDeviceAccounts + listOfNotNull(
                    previous?.takeIf {
                        it.accessToken.isNotBlank() && it.accessToken != account.accessToken && it.deviceId != account.deviceId
                    }
                )
                ).distinctBy { it.key to it.accessToken }
        )
        persistence.writeSignIn(json.encodeToString(next), headers)
        mutableSnapshots.value = next
        previous
    }

    /** Replace matching credentials without resurrecting a removed or concurrently replaced viewer. */
    suspend fun replaceCredentials(expected: List<Account>, replacements: List<Account>): Boolean = mutex.withLock {
        require(expected.map { it.key }.toSet() == replacements.map { it.key }.toSet())
        val before = loadLocked()
        if (expected.any { old -> before.accounts.firstOrNull { it.key == old.key } != old }) return@withLock false
        val byKey = replacements.associateBy { it.key }
        val next = before.copy(
            accounts = before.accounts.map { byKey[it.key] ?: it },
            retiredDeviceAccounts = (before.retiredDeviceAccounts + expected).distinctBy { it.key to it.accessToken }
        )
        persistence.write(json.encodeToString(next))
        mutableSnapshots.value = next
        true
    }

    /** Notes since when each of [asked] has been owed, and lets the ones older than [longest] go without the server's answer. */
    suspend fun ageRetirements(asked: List<Account>, now: Long, longest: Long) {
        val theirs = asked.map { it.key to it.accessToken }.toSet()
        fun Account.asked() = (key to accessToken) in theirs

        // A date still to come was noted while the clock was wrong.
        fun Account.since() = owedSince?.coerceAtMost(now) ?: now
        if (snapshots.value.retiredDeviceAccounts.none { it.asked() && (it.owedSince != it.since() || now - it.since() > longest) }) return
        update { snapshot ->
            snapshot.copy(
                retiredDeviceAccounts = snapshot.retiredDeviceAccounts.mapNotNull {
                    val since = it.since()
                    when {
                        !it.asked() -> it
                        now - since > longest -> null
                        else -> it.copy(owedSince = since)
                    }
                }
            )
        }
    }

    suspend fun completeDeviceRetirement(account: Account) = update { snapshot ->
        snapshot.copy(
            retiredDeviceAccounts = snapshot.retiredDeviceAccounts.filterNot {
                it.key == account.key && it.accessToken == account.accessToken && it.deviceId == account.deviceId
            }
        )
    }

    suspend fun deferDeviceUpgrade(serverId: String, untilMillis: Long) = update {
        it.copy(deviceUpgradeRetryAfter = it.deviceUpgradeRetryAfter + (serverId to untilMillis))
    }

    /** Public metadata cannot replace identity, addresses or credentials, including after a delayed reply. */
    suspend fun refreshServer(expected: Server, reported: Server) = mutex.withLock {
        if (reported.id != expected.id) return@withLock
        val before = loadLocked()
        val after = before.copy(
            lastServer = before.lastServer?.let { server ->
                if (server.id == expected.id && server.url == expected.url) {
                    server.copy(name = reported.name, version = reported.version)
                } else {
                    server
                }
            },
            accounts = before.accounts.map { account ->
                if (account.server.id == expected.id && account.server.url == expected.url) {
                    account.copy(server = account.server.copy(name = reported.name, version = reported.version))
                } else {
                    account
                }
            }
        )
        if (after == before) return@withLock
        persistence.write(json.encodeToString(after))
        mutableSnapshots.value = after
    }

    suspend fun select(key: String?) = update { snapshot ->
        // Not shown: a mistake in the code.
        require(key == null || snapshot.accounts.any { it.key == key }) { "That account is not saved." }
        snapshot.copy(currentKey = key)
    }

    suspend fun expire(key: String, accessToken: String) = update { snapshot ->
        snapshot.copy(
            accounts = snapshot.accounts.map {
                if (it.key == key &&
                    it.accessToken == accessToken
                ) {
                    it.copy(accessToken = "", expired = true)
                } else {
                    it
                }
            }
        )
    }

    /**
     * AUTH-10: end a session without forgetting its account card. Local private state is discarded before logout;
     * network revocation uses the caller's captured credential and cannot restore this token on failure. With [owed] the
     * credential waits in [AccountSnapshot.retiredDeviceAccounts] until the server has cancelled it.
     */
    suspend fun signOutKeepingAccount(key: String, owed: Boolean = false) = update { snapshot ->
        snapshot.copy(
            accounts = snapshot.accounts.map {
                if (it.key == key) it.copy(accessToken = "", expired = true, signedOut = true) else it
            },
            currentKey = snapshot.currentKey.takeUnless { it == key },
            recentSearches = snapshot.recentSearches - key,
            homePreferences = snapshot.homePreferences - key,
            pendingHomePreferences = snapshot.pendingHomePreferences - key,
            showWatched = snapshot.showWatched - key,
            retiredDeviceAccounts = snapshot.retired(owed) { it.key == key },
            lastServer = snapshot.accounts.firstOrNull { it.key == key }?.server ?: snapshot.lastServer
        )
    }

    /** Forget one viewer, retaining the public server for another sign-in. */
    suspend fun removeAccount(key: String, owed: Boolean = false) = update { snapshot ->
        snapshot.copy(
            accounts = snapshot.accounts.filterNot { it.key == key },
            currentKey = snapshot.currentKey.takeUnless { it == key },
            recentSearches = snapshot.recentSearches - key,
            homePreferences = snapshot.homePreferences - key,
            pendingHomePreferences = snapshot.pendingHomePreferences - key,
            showWatched = snapshot.showWatched - key,
            retiredDeviceAccounts = snapshot.retired(owed) { it.key == key },
            // Retain only the public server record, never the signed-out user's identity or token.
            lastServer = snapshot.accounts.firstOrNull { it.key == key }?.server ?: snapshot.lastServer
        )
    }

    /** A server entry is an exact identity/address pair; other addresses stay independent. */
    suspend fun removeServer(server: Server, owed: Boolean = false) = update { snapshot ->
        val removed = snapshot.accounts.filter { it.server.id == server.id && it.server.url == server.url }.map { it.key }.toSet()
        snapshot.copy(
            accounts = snapshot.accounts.filterNot { it.key in removed },
            currentKey = snapshot.currentKey.takeUnless { it in removed },
            recentSearches = snapshot.recentSearches - removed,
            homePreferences = snapshot.homePreferences - removed,
            pendingHomePreferences = snapshot.pendingHomePreferences - removed,
            showWatched = snapshot.showWatched - removed,
            retiredDeviceAccounts = snapshot.retired(owed) { it.server.id == server.id && it.server.url == server.url },
            deviceUpgradeRetryAfter = snapshot.deviceUpgradeRetryAfter - server.id,
            lastServer = snapshot.lastServer?.takeUnless { it.id == server.id && it.url == server.url }
        )
    }

    suspend fun recordSearch(key: String, query: String) = update { snapshot ->
        val term = normalizeSearch(query)
        if (term.length < 2 || snapshot.accounts.none { it.key == key }) {
            snapshot
        } else {
            val recent = listOf(term) + snapshot.recentSearches[key].orEmpty().filterNot { it.equals(term, ignoreCase = true) }
            snapshot.copy(recentSearches = snapshot.recentSearches + (key to recent.take(8)))
        }
    }

    suspend fun saveHomePreferences(key: String, preferences: HomePreferences, pending: Boolean) = update { snapshot ->
        // Not shown: a mistake in the code.
        require(snapshot.accounts.any { it.key == key }) { "That account is not saved." }
        snapshot.copy(
            homePreferences = snapshot.homePreferences + (key to preferences),
            pendingHomePreferences = if (pending) snapshot.pendingHomePreferences + key else snapshot.pendingHomePreferences - key
        )
    }

    /** A Home read can outlive its session: nothing is kept for a viewer who has signed out meanwhile (AUTH-10). */
    suspend fun saveShowWatched(key: String, dates: Map<String, String>) = update { snapshot ->
        if (snapshot.accounts.none { it.key == key && !it.signedOut }) {
            snapshot
        } else {
            snapshot.copy(showWatched = snapshot.showWatched + (key to dates))
        }
    }

    suspend fun clearSearches(key: String) = update { it.copy(recentSearches = it.recentSearches - key) }

    /** The credentials still to be cancelled after [leaving] go: theirs too when that is [owed], without the viewer's name. */
    private fun AccountSnapshot.retired(owed: Boolean, leaving: (Account) -> Boolean): List<Account> {
        if (!owed) return retiredDeviceAccounts.filterNot(leaving)
        val theirs = accounts.filter {
            leaving(it) && it.accessToken.isNotBlank()
        }.map { Account(it.server, User(it.user.id, ""), it.accessToken, deviceId = it.deviceId) }
        return (retiredDeviceAccounts + theirs).distinctBy { it.key to it.accessToken }
    }

    private suspend fun loadLocked(): AccountSnapshot {
        if (!loaded) {
            val text = persistence.read()
            val snapshot = text?.let { json.decodeFromString<AccountSnapshot>(it) } ?: AccountSnapshot()
            mutableSnapshots.value = snapshot.copy(currentKey = snapshot.currentAccount?.key)
            loaded = true
        }
        return mutableSnapshots.value
    }

    private suspend fun update(transform: (AccountSnapshot) -> AccountSnapshot) = mutex.withLock {
        val next = transform(loadLocked())
        persistence.write(json.encodeToString(next))
        mutableSnapshots.value = next
    }
}
