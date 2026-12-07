/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import java.util.Locale

/** Exact Android default-stream policy; server indices carry the viewer's language and subtitle mode. */
object StreamDefaults {
    fun choose(streams: List<MediaStream>, type: MediaStreamType, serverIndex: Int?, preferredLanguage: String): Int {
        // A null server subtitle index means its user mode selected no subtitles (for example None).
        if (type == MediaStreamType.Subtitle) return serverIndex ?: -1
        val preferred = language(preferredLanguage)
        return serverIndex?.takeIf { it >= 0 } ?: streams.firstOrNull { it.type == type && it.isDefault }?.index
            ?: streams.firstOrNull { it.type == type && preferred != null && language(it.language) == preferred }?.index
            ?: if (type == MediaStreamType.Audio) streams.firstOrNull { it.type == type }?.index ?: -1 else -1
    }

    /** Select the equivalent option without rewriting the saved server preference. */
    fun languagePreferenceOption(saved: String?, options: List<String>): String {
        val raw = saved?.trim().orEmpty()
        val key = language(raw) ?: return ""
        return options.firstOrNull { language(it) == key } ?: raw
    }

    fun language(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", ignoreCase = true) }?.let {
        val tag = iso6392ToPart1(it)
        val iso3 = runCatching { Locale.forLanguageTag(tag).isO3Language }.getOrDefault(it.lowercase())
            .takeIf(String::isNotBlank) ?: it.lowercase()
        canonicalIso6392Primary(iso3)
    }
}
