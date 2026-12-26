package app.pictureshow.core

import io.ktor.http.Url

/** What it throws is for developers; a viewer reads [ADDRESS_HELP]. */
object AddressCandidates {
    /** Scheme-less input tries HTTPS first. Explicit schemes and ports are respected. */
    fun build(input: String): List<String> {
        val text = input.trim().trimEnd('/')
        // Not shown: see above.
        require(text.isNotBlank() && text.none { it.isWhitespace() }) { "Enter a server address." }
        val explicitScheme = text.contains("://")
        val parsed = try {
            Url(if (explicitScheme) text else "https://$text")
        } catch (_: Exception) {
            // Not shown: see above.
            throw IllegalArgumentException("Enter a valid server address.")
        }
        // Not shown: see above.
        require(parsed.protocol.name in listOf("http", "https")) { "Use an HTTP or HTTPS address." }
        require(parsed.host.isNotBlank() && parsed.user == null && parsed.password == null) {
            // Not shown: see above.
            "Enter a server address without credentials."
        }
        // Not shown: see above.
        require(parsed.parameters.isEmpty() && parsed.fragment.isEmpty()) { "Remove the query or fragment from the server address." }
        val authority = text.substringAfter("://", text).substringBefore('/')
        val explicitPort = if (authority.startsWith('[')) {
            authority.substringAfter(']', "").startsWith(':')
        } else {
            authority.contains(':')
        }
        // Not shown: see above.
        require(parsed.port in 1..65535) { "Use a port between 1 and 65535." }
        // Not shown: see above.
        val host = requireNotNull(canonicalServerHost(parsed.host)) { "Enter a valid server address." }
        val path = parsed.encodedPath.trimEnd('/')
        val schemes = if (explicitScheme) listOf(parsed.protocol.name) else listOf("https", "http")
        return schemes.flatMap { scheme ->
            val ports = if (explicitPort) {
                listOf(parsed.port)
            } else if (scheme == "https") {
                listOf(443, 8920)
            } else {
                listOf(80, 8096)
            }
            ports.map { port ->
                val suffix = if ((scheme == "https" && port == 443) || (scheme == "http" && port == 80)) "" else ":$port"
                "$scheme://$host$suffix$path"
            }
        }.distinct()
    }

    /**
     * AUTH-29: whether the viewer is asked before [url], which answered for what they typed. Without encryption anybody
     * on the way can answer, so away from home it is never a quiet second choice. Who types http:// has said it.
     */
    fun asksFirst(input: String, url: String): Boolean = "://" !in input && url.startsWith("http://") && !leadsHome(serverHost(url))

    /**
     * An address some machine named, on the network or in a code. Its http:// isn't the viewer's word, so away from home
     * it is looked up like one typed without it: https first, then the question.
     */
    fun suggested(address: String): String {
        val text = address.trim()
        if (!text.startsWith("http://", ignoreCase = true) || leadsHome(serverHost(text))) return text
        return text.substring("http://".length)
    }

    /**
     * Where a server at [url] sends on to its own https address, the address to use from then on. Only on the same host:
     * without encryption anybody could have written that answer, and another host's certificate proves nothing here.
     */
    fun movedToHttps(url: String, path: String, location: String): String? {
        if (!url.startsWith("http://") || !location.startsWith("https://", ignoreCase = true)) return null
        val target = location.substringBefore('#').substringBefore('?')
        if (!target.endsWith("/$path", ignoreCase = true)) return null
        val base = runCatching { build(target.dropLast(path.length + 1)) }.getOrNull()?.firstOrNull() ?: return null
        return base.takeIf { serverHost(it).equals(serverHost(url), ignoreCase = true) }
    }
}
