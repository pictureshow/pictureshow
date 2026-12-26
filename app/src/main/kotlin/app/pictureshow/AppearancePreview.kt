/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */

package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.KeptHome
import app.pictureshow.core.MediaItem
import app.pictureshow.core.heroBackdrop
import app.pictureshow.core.heroFacts
import app.pictureshow.core.heroLogo
import app.pictureshow.core.imageRefUrl
import app.pictureshow.ui.CatalogWatchedBadge
import app.pictureshow.ui.LocalLook
import app.pictureshow.ui.LogoFit
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType
import app.pictureshow.ui.titleStyle
import coil3.compose.AsyncImage

internal class AppearanceSample(val account: Account, val item: MediaItem)

/** A film with a picture and lettering of its own, from this viewer's Home; null for a viewer without one. */
@Composable
internal fun rememberAppearanceSample(): AppearanceSample? {
    val koin = remember { org.koin.mp.KoinPlatform.getKoinOrNull() }
    val keep = remember { koin?.getOrNull<HomeKeep>() } ?: return null
    val accounts = remember { koin?.getOrNull<AccountStore>() } ?: return null
    fun sample(account: Account, home: KeptHome?) = home?.rows.orEmpty().flatMap { it.items }
        .firstOrNull { it.type == "Movie" && heroBackdrop(it) != null && heroLogo(it) != null }
        ?.let { AppearanceSample(account, it) }
    // There in the first frame when Home is in memory, so the rows don't move down under the remote.
    val atHand = remember { accounts.snapshots.value.currentAccount?.let { sample(it, keep.held(it)) } }
    val shown by produceState(atHand) {
        if (value == null) value = accounts.load().currentAccount?.let { sample(it, keep.read(it)) }
    }
    return shown
}

/** That film as the switches under it leave it. */
@Composable
internal fun AppearancePreview(sample: AppearanceSample, touch: Boolean) {
    val account = sample.account
    val item = sample.item
    val look = LocalLook.current
    val chosen = appearance()
    val height = if (touch) 160.dp else 150.dp
    val inset = if (touch) 16.dp else 20.dp
    val corner = if (touch) TouchLook.pictureRadius else TvLook.pictureRadius
    Box(
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(corner))
            .background(look.panel).clearAndSetSemantics {}
    ) {
        val backdrop = shownBackdrop(item)
        if (backdrop != null) {
            AsyncImage(
                remember(backdrop) { imageRefUrl(account.server, backdrop, 1280) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // Faces are in the upper half of most pictures.
                alignment = BiasAlignment(0f, -.6f),
                modifier = Modifier.fillMaxSize()
            )
            Box(Modifier.fillMaxSize().sideShade(look.page, .85f, .35f, 0f))
        }
        Column(
            Modifier.align(Alignment.BottomStart).padding(inset).widthIn(max = if (touch) 200.dp else 380.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val logo = shownLogo(item)
            when {
                !touch -> HeroLogoOrTitle(item, account, 56.dp, maxLines = 1)
                logo != null -> TouchHeroLogo(logo, account, item.name, false, LogoFit(9_000f, 180.dp, 56.dp, 0.dp))
                else -> androidx.compose.material3.Text(item.name, style = titleStyle(), maxLines = 2)
            }
            BasicText(
                heroFactsLine(heroFacts(item, remember { System.currentTimeMillis() })),
                style = (if (touch) MaterialTheme.typography.bodyMedium else TvType.small).copy(color = look.text),
                maxLines = 1
            )
        }
        Box(
            Modifier.align(Alignment.CenterEnd).padding(inset).fillMaxHeight().heightIn(max = height).aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(corner))
        ) {
            CatalogArtwork(item, account, wide = false, modifier = Modifier.fillMaxSize())
            if (chosen.ticks) CatalogWatchedBadge(item.copy(userData = item.userData.copy(played = true)), Modifier.align(Alignment.TopEnd))
        }
    }
}
