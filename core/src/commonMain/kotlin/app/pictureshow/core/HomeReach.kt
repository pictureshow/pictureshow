/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/** HOME-09: what Home or Libraries says about the server, above whatever the page still shows. */
enum class HomeNoticeKind { None, Error, DownloadsFirst, ShowingEarlier }

data class HomeNotice(
    val kind: HomeNoticeKind,
    val text: String? = null,
    /** Watch downloads comes first when it's offered, Retry second (offline.md, "Saved films come first"). */
    val watchDownloads: Boolean = false,
    val retry: Boolean = false
)

val homeUnreachableDownloadsText: String get() = tr("Could not reach the server. Your downloads still play.")

// Not shown: the English of homeUnreachableDownloadsText, for a caller that needs a constant.
const val HOME_UNREACHABLE_DOWNLOADS_TEXT = "Could not reach the server. Your downloads still play."

/**
 * A server's name inside a sentence. One nobody chose (a container's id, which Jellyfin uses until it's given a name)
 * says nothing to a viewer, so it reads "your server". In English only: a sentence about the server is written out whole,
 * as [cantReachServer] is.
 */
fun spokenServerName(name: String?): String {
    val trimmed = name?.trim().orEmpty()
    return when {
        // Not shown: see above.
        trimmed.isEmpty() -> "the server"
        // Not shown: see above.
        isServerId(trimmed) -> "your server"
        else -> trimmed
    }
}

private fun isServerId(name: String): Boolean {
    val id = name.replace("-", "")
    return id.length >= 12 && id.any(Char::isDigit) && id.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
}

/** The server by the name [spokenServerName] gives it, each in its own sentence: other languages bend the noun. */
internal fun cantReachServer(name: String?): String {
    val trimmed = name?.trim().orEmpty()
    return when {
        trimmed.isEmpty() -> tr("Can't reach the server.")
        isServerId(trimmed) -> tr("Can't reach your server.")
        else -> tr("Can't reach {server}.", "server" to trimmed)
    }
}

/**
 * A server out of reach (no answer at all, not a refusal) with something still on the page keeps that page and says
 * so in one line, naming the server, with the way to downloads when this viewer has ready ones. With nothing left on
 * the page, ready downloads lead. Anything else is the read's own error.
 */
fun homeNotice(
    unreachable: Boolean,
    error: String?,
    hasContent: Boolean,
    hasDownloads: Boolean,
    serverName: String?,
    /** Why it is out of reach, once that is known. */
    reach: ServerReach? = null,
    // Not shown: the device's English name, which picks the sentence (ServerReach.kt).
    device: String = "this device"
): HomeNotice = when {
    unreachable && hasContent -> HomeNotice(
        HomeNoticeKind.ShowingEarlier,
        sentences(listOf(homeReachLead(reach ?: ServerReach.Unreachable, device, serverName), tr("Showing what was loaded earlier."))),
        watchDownloads = hasDownloads,
        retry = true
    )
    unreachable && hasDownloads ->
        HomeNotice(
            HomeNoticeKind.DownloadsFirst,
            if (reach == null || reach == ServerReach.Unreachable) {
                homeUnreachableDownloadsText
            } else {
                sentences(listOf(homeReachLead(reach, device, serverName), tr("Your downloads still play.")))
            },
            watchDownloads = true,
            retry = true
        )
    unreachable && reach != null -> HomeNotice(HomeNoticeKind.Error, homeReachLead(reach, device, serverName), retry = true)
    error != null -> HomeNotice(HomeNoticeKind.Error, error, retry = true)
    else -> HomeNotice(HomeNoticeKind.None)
}

/**
 * HOME-09: how long Home waits before it asks an unreachable server again, by how many times it has asked. Quick at
 * first, for a television whose network comes up a moment after its screen, then often enough that a server coming back is
 * soon seen: the question is one ping. After about three minutes the server is off rather than away, and it is asked less.
 */
fun homeReachRetryMillis(attempt: Int): Long = when {
    attempt <= 0 -> 3_000
    attempt < 36 -> 5_000
    else -> 30_000
}

/**
 * HOME-10: a Home row whose heading leads somewhere. The Libraries row opens the Libraries root and a library's Latest
 * row opens that library; every other row's heading is a plain heading, so nothing looks tappable that isn't.
 * Returns `libraries`, `library:<id>` or null.
 */
fun homeRowDestination(rowKey: String): String? = when {
    rowKey == "libraries" -> "libraries"
    rowKey.startsWith("latest:") && rowKey.length > "latest:".length -> "library:" + rowKey.removePrefix("latest:")
    else -> null
}
