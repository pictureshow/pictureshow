/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.BlurHash
import app.pictureshow.core.HeroFacts
import app.pictureshow.core.HeroSwitch
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.blurHashFor
import app.pictureshow.core.detailPillTimeLeft
import app.pictureshow.core.heroBackdrop
import app.pictureshow.core.heroFacts
import app.pictureshow.core.heroLogo
import app.pictureshow.core.heroSummary
import app.pictureshow.core.imageRefUrl
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.LogoFit
import app.pictureshow.ui.Motion
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.look.sizeOf
import app.pictureshow.ui.rememberPictureInMemory
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * HOME-29: the screen-side holder around core's [HeroSwitch] — the switch itself plus the art reports the screen makes.
 * Plain state, no clock of its own: the caller passes every wall clock through [focus], [settled] and [tick].
 */
@Stable
internal class HeroSwitchState(private val clock: () -> Long = { android.os.SystemClock.uptimeMillis() }) {
    /** The switch's own state (shown, pending, settled art); screens read it, only [focus], [settled] and [tick] change it. */
    var switch by mutableStateOf(HeroSwitch())
        private set

    /** Art that loaded (not failed) for the hero, so the screen can show the logo without the name flashing first. */
    val loaded = mutableStateMapOf<ImageRef, Unit>()

    /** HOME-29: the decoded art the prefetch waited for, so a switch draws its picture without a request of its own. */
    private val art = mutableStateMapOf<ImageRef, coil3.Image>()

    /**
     * HOME-29: where the title and the backdrop are in their change, 1f at rest. When [shown] changes it drops to 0 and
     * an effect in [HeroSwitchEffects] brings it back over [HERO_SWITCH_FADE_MILLIS]; both halves read this one value.
     */
    var fade by mutableStateOf(1f)
        private set

    /** HOME-29: the hero leaving, held so its picture can stay under the incoming one for the whole fade. */
    var outgoing: MediaItem? by mutableStateOf(null)
        private set

    /**
     * HOME-29: how many times [shown] has changed. The fade effect keys on this so a new switch (a fresh fade) starts
     * a new run instead of the old one finishing the old fade.
     */
    var switchCount by mutableStateOf(0)
        private set

    /** The hero currently on screen: the shown item, or nothing before the first focus. */
    val shown: MediaItem? get() = switch.shown

    /** Focus moved to [item]. With nothing shown yet, [fallback] (the hero the page already draws) counts as shown. */
    fun focus(item: MediaItem, fallback: MediaItem? = null) {
        val base = if (switch.shown == null && fallback != null) switch.copy(shown = fallback) else switch
        assign(base.focus(item, clock()))
    }

    /**
     * The art request for [ref] finished; [loaded] false when it failed. [image] is the decoded art itself, kept so a
     * switch can draw it in the same frame; it is held only when the request reported it loaded, and only while [ref]
     * belongs to the shown, outgoing or pending hero. A failure forgets that [ref] ever loaded, so a logo that fails now
     * no longer hides the name.
     */
    fun settled(ref: ImageRef, loaded: Boolean, image: coil3.Image? = null) {
        if (loaded) {
            if (this.loaded.size >= 64) this.loaded.clear()
            this.loaded[ref] = Unit
            // Held before the switch moves, so the switch this report completes keeps it in the same state change.
            if (image != null && held(ref)) art[ref] = image
        } else {
            this.loaded.remove(ref)
            art.remove(ref)
        }
        assign(switch.artSettled(ref, clock()))
    }

    /** A moment has passed: re-check the switch against the clock (settle, art budget). */
    fun tick() {
        assign(switch.tick(clock()))
    }

    /**
     * Settles [ref] at once when its decoded art is already held (two episodes of one series share their backdrop and
     * logo), and says so; false when it must be fetched. Asking again would gain nothing, and a failed second fetch
     * would let go of a picture still on screen.
     */
    fun settleHeld(ref: ImageRef): Boolean {
        val held = art[ref] ?: return false
        settled(ref, true, held)
        return true
    }

    /** The decoded art held for [ref], or null when nothing is held for it (never loaded, failed, or dropped). */
    fun image(ref: ImageRef): coil3.Image? = art[ref]

    /** HOME-29: the fade the effect moved it to. At 1 the outgoing hero and the art only it needed are let go. */
    fun advanceFade(p: Float) {
        fade = p.coerceIn(0f, 1f)
        if (fade >= 1f) {
            outgoing = null
            art.keys.retainAll(::held)
        }
    }

    /**
     * Every change to the switch goes through here, so [shown] changing starts the fade in the same state change that
     * shows the new hero, and art no hero still needs is dropped whatever the change was.
     */
    private fun assign(next: HeroSwitch) {
        val from = switch.shown
        val to = next.shown
        switch = next
        if (from != null && to != null && to.id != from.id) {
            // The hero leaving is the one shown before this change. A switch that lands mid-fade keeps whichever picture
            // was the more visible as the one underneath, so the scene never jumps to a picture that had barely appeared.
            val stay = outgoing?.takeIf { fade < .5f && it.id != to.id }
            outgoing = stay ?: from
            fade = 0f
            switchCount++
        }
        art.keys.retainAll(::held)
    }

    /** True when [ref] is art of the shown, the outgoing or the pending hero, the only art worth keeping decoded. */
    private fun held(ref: ImageRef): Boolean = listOfNotNull(switch.shown, outgoing, switch.pending).any { item ->
        heroBackdrop(item) == ref || heroLogo(item) == ref
    }
}

@Composable
internal fun rememberHeroSwitchState(): HeroSwitchState = remember { HeroSwitchState() }

/** The one URL per art kind for a hero, so the prefetch and the drawn image hit the same cache entry. */
internal fun heroArtUrl(account: Account, ref: ImageRef): String =
    if (ref.type == "Logo") imageRefUrl(account.server, ref, 800) else imageRefUrl(account.server, ref, 1280, quality = 85)

/**
 * The effect that feeds a [HeroSwitchState]: it requests the art the switch waits for, keeps the decoded pictures so a
 * switch can draw them at once, wakes the switch at its deadlines and runs the fade (HOME-29). Call once per screen.
 */
@Composable
internal fun HeroSwitchEffects(state: HeroSwitchState, account: Account) {
    val context = LocalContext.current
    LaunchedEffect(state, account.server) {
        val pending = HashMap<ImageRef, coil3.request.Disposable>()
        var pendingItem: MediaItem? = null
        try {
            while (true) {
                val s = state.switch
                val now = android.os.SystemClock.uptimeMillis()
                if (s.pending !== pendingItem) {
                    // A new hero waits: drop its predecessor's requests so they stop counting as wanted art.
                    pending.values.forEach { runCatching { it.dispose() } }
                    pending.clear()
                    pendingItem = s.pending
                }
                s.wantedArt(now).forEach { ref ->
                    if (ref !in pending && !state.settleHeld(ref)) {
                        pending[ref] = SingletonImageLoader.get(context).enqueue(
                            (
                                if (ref.type ==
                                    "Logo"
                                ) {
                                    logoRequest(context, heroArtUrl(account, ref))
                                } else {
                                    ImageRequest.Builder(context).data(heroArtUrl(account, ref))
                                }
                                )
                                .listener(
                                    onSuccess = { _, result -> state.settled(ref, true, result.image) },
                                    onError = { _, _ -> state.settled(ref, false) }
                                )
                                .build()
                        )
                    }
                }
                val wake = s.nextWakeMillis(now)
                // Wake at the deadline, or as soon as the switch changes (focus moved, art settled), whichever first.
                if (wake == null) {
                    snapshotFlow { state.switch }.first { it != s }
                } else {
                    withTimeoutOrNull(wake - now) { snapshotFlow { state.switch }.first { it != s } }
                }
                state.tick()
            }
        } catch (e: CancellationException) {
            pending.values.forEach { runCatching { it.dispose() } }
            pending.clear()
            throw e
        }
    }
    // HOME-29: the one value both halves of the hero read. Every switch drops it to 0 and bumps the counter, so each
    // switch gets its own run; collectLatest cancels a run the moment the next switch begins, so no two fades fight over
    // the value, and a fade left unfinished when the screen went away finishes when it comes back.
    LaunchedEffect(state) {
        snapshotFlow { state.switchCount }.collectLatest {
            if (state.fade < 1f) {
                animate(state.fade, 1f, animationSpec = tween(HERO_SWITCH_FADE_MILLIS, easing = Motion.curve)) { value, _ ->
                    state.advanceFade(value)
                }
            }
        }
    }
}

/**
 * HOME-23: a BlurHash drawn small and scaled up; null for a malformed hash, so the caller keeps its tint.
 * Decoded once per hash and shared: a shelf recomposes its tiles as it scrolls, and a fresh bitmap per tile per pass was
 * main-thread decoding plus a new texture upload each time.
 */
@Composable
internal fun rememberBlurHash(hash: String?, width: Int = 32, height: Int = 18): ImageBitmap? = remember(hash, width, height) {
    hash?.let { blurHashBitmap(it, width, height) }
}

private const val BLURHASH_CACHE_ENTRIES = 256

/** A 32x18 placeholder is about 2 KB, so the whole cache stays near half a megabyte. */
private val blurHashBitmaps = android.util.LruCache<String, ImageBitmap>(BLURHASH_CACHE_ENTRIES)

private val malformedBlurHashes = android.util.LruCache<String, Boolean>(BLURHASH_CACHE_ENTRIES)

internal fun blurHashBitmap(hash: String, width: Int, height: Int): ImageBitmap? {
    val key = "$width:$height:$hash"
    blurHashBitmaps.get(key)?.let { return it }
    if (malformedBlurHashes.get(key) != null) return null
    val pixels = BlurHash.decode(hash, width, height)
    if (pixels == null) {
        malformedBlurHashes.put(key, true)
        return null
    }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap().also { blurHashBitmaps.put(key, it) }
}

/**
 * A loading tile that is never flat grey: the item's own BlurHash when the server sent one, else a dim tint whose hue comes
 * from the item id, so neighbouring tiles differ and the shelf reads as artwork arriving rather than empty boxes.
 */
@Composable
internal fun ArtPlaceholder(item: MediaItem, ref: ImageRef?, modifier: Modifier = Modifier) {
    val blur = rememberBlurHash(ref?.let { blurHashFor(item, it) })
    // A playlist with no picture of its own is a list, not a title arriving: a quiet neutral surface, not a random hue
    // (judgement r6 item 9; a row of them read as arbitrary colour swatches).
    Box(modifier.background(if (item.type == "Playlist") PlaylistSurface else placeholderTint(item.id))) {
        if (blur != null) {
            Image(blur, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

private val PlaylistSurface = Brush.linearGradient(listOf(DarkLook.raised, DarkLook.panel))

/** A dim, slightly coloured gradient seeded by [seed]; dark enough that white text on it stays readable. */
internal fun placeholderTint(seed: String): Brush {
    val hue = ((seed.hashCode() and 0x7FFFFFFF) % 360).toFloat()
    val top = Color.hsl(hue, 0.28f, 0.22f)
    val bottom = Color.hsl((hue + 24f) % 360f, 0.30f, 0.14f)
    return Brush.linearGradient(listOf(top, bottom))
}

/**
 * HOME-20: the full-bleed art behind the focused title. It crossfades when the title changes, draws the BlurHash first,
 * and fades into [background] on its left and bottom so text and shelves in front of it stay readable.
 * Every fade is paint alpha on the images themselves, never a layer alpha: a layer alpha below 1 renders the whole
 * screen-sized box offscreen, and allocating those per focus move crashed the TV emulator's renderer (OBSERVED leg 188).
 *
 * The hero is the largest blended area on Home, and TV GPUs are fill-bound there (Part R, projector framestats), so it
 * draws as few full-size layers as it can: when the incoming picture has loaded in time, it fades in over the outgoing
 * one held whole, so neither BlurHash is drawn and the scene never dips toward [background] halfway. A picture that
 * hasn't loaded in time fades through its BlurHash as before.
 *
 * With a [switch] it draws from that state in the frame the title changes: the outgoing hero's picture stays whole
 * while the incoming one comes up at the switch's [HeroSwitchState.fade], and both are drawn straight from the art the
 * switch kept, so no request or effect sits between the switch and the frame that shows it. Where nothing is held (the
 * first hero of a page, a failed or budgeted picture) each side falls back to the path above, still at the same fade.
 */
@Composable
internal fun HeroBackdrop(
    item: MediaItem?,
    account: Account,
    background: Color,
    modifier: Modifier = Modifier,
    /** How long focus must rest before a change swaps the picture; a HeroSwitch-driven screen passes 0. */
    settleMillis: Long = BACKDROP_SETTLE_MILLIS,
    /** How long a change waits for its picture; a HeroSwitch-driven screen passes [HERO_SWITCH_READY_MILLIS]. */
    readyMillis: Long = BACKDROP_READY_MILLIS,
    /** How long the crossfade between the outgoing and incoming picture runs; a HeroSwitch-driven screen passes [HERO_SWITCH_FADE_MILLIS]. */
    fadeMillis: Int = BACKDROP_FADE_MILLIS,
    /**
     * The hero switch this backdrop follows: with it, its pictures change from the switch's own state and fade, and the
     * three times above are ignored; null draws exactly as this has always drawn.
     */
    switch: HeroSwitchState? = null,
    shade: HeroShade = HeroShade.HOME
) {
    if (!appearance().backdrops) {
        Box(modifier.background(background))
        return
    }
    val ref = item?.let(::heroBackdrop)
    if (switch != null) {
        HeroSwitchedBackdrop(item, switch, account, background, shade, modifier)
        return
    }
    val target = ref?.let { BackdropArt(it, blurHashFor(item, it)) }
    // Keyed on the image, not the item: a fresher copy of the same title must not fade its own picture out and in.
    var current by remember { mutableStateOf(target) }
    var previous by remember { mutableStateOf<BackdropArt?>(null) }
    val progress = remember { Animatable(1f) }
    // Pictures that have loaded, so a change can wait briefly for its picture instead of fading through a placeholder.
    val loaded = remember { mutableStateMapOf<ImageRef, Unit>() }
    var over by remember { mutableStateOf(false) }
    LaunchedEffect(target?.ref) {
        if (target?.ref != current?.ref) {
            // While focus travels the picture waits for it to rest, so a shelf crossed at key-repeat speed loads no
            // backdrops it would only throw away (each swap of a full-screen image crashed the TV emulator's renderer at
            // three moves a second, OBSERVED leg 188). The first picture comes at once.
            if (current != null) delay(settleMillis)
            // Interrupted halfway, the change keeps whichever picture was the more visible as the outgoing one.
            if (previous == null || progress.value >= .5f) previous = current
            current = target
            over = false
            progress.snapTo(0f)
        }
        // A change runs to its end even when focus left before it finished and came back to its picture: otherwise the
        // hero would stay on the outgoing picture, or a blend of the two, under this title until the next change.
        if (progress.value < 1f) {
            val incoming = current
            if (previous != null && incoming != null && progress.value == 0f) {
                over = withTimeoutOrNull(readyMillis) { snapshotFlow { incoming.ref in loaded }.first { it } } != null
            }
            progress.animateTo(1f, tween(fadeMillis))
            previous = null
            over = false
        }
    }
    Box(modifier.clearAndSetSemantics {}) {
        // One keyed loop, so the outgoing picture keeps its loaded state when it moves from current to previous.
        listOfNotNull(previous, current).forEach { art ->
            key(art.ref) {
                // A picture counts as loaded only while it is on screen: one that left and comes back loads again.
                DisposableEffect(Unit) { onDispose { loaded.remove(art.ref) } }
                val incoming = art === current
                BackdropImage(
                    art,
                    account,
                    alpha = when {
                        incoming -> progress.value
                        over -> 1f
                        else -> 1f - progress.value
                    },
                    // Over a whole outgoing picture the incoming one needs no placeholder under it.
                    placeholder = !(incoming && over),
                    onLoaded = { loaded[art.ref] = Unit }
                )
            }
        }
        PictureShade(shade, current?.let { heroArtUrl(account, it.ref) }, current?.ref in loaded, background)
    }
}

/**
 * HOME-29: the backdrop half of a switched hero, drawing in the frame its switch shows the new title: the outgoing
 * hero's picture at full alpha with the incoming one over it at the switch's [HeroSwitchState.fade]. Each side is the
 * art the switch kept when there is any — drawn straight from it, with no request or effect in between — else the
 * ordinary [BackdropImage] path (BlurHash, then the picture) at the same fade.
 */
@Composable
private fun HeroSwitchedBackdrop(
    item: MediaItem?,
    switch: HeroSwitchState,
    account: Account,
    background: Color,
    shade: HeroShade,
    modifier: Modifier
) {
    var firstArrived by remember { mutableStateOf<ImageRef?>(null) }
    // Keyed on ImageRef, not the item: the page may hand over a fresher copy of the same title (rememberHomeHeroShown).
    val incomingArt = item?.let { shown -> heroBackdrop(shown)?.let { BackdropArt(it, blurHashFor(shown, it)) } }
    // The outgoing hero's picture stays whole under the incoming one for the whole fade, then goes. Two episodes of one
    // series share their series' backdrop: then there is one picture, and it does not fade at all.
    val outgoing = switch.outgoing
    val leavingArt = outgoing?.let { leaving -> heroBackdrop(leaving)?.let { BackdropArt(it, blurHashFor(leaving, it)) } }
    val samePicture = leavingArt != null && leavingArt.ref == incomingArt?.ref
    val outgoingArt = leavingArt.takeUnless { samePicture }
    val fade = if (samePicture) 1f else switch.fade
    // The outgoing picture stays whole only under an incoming picture that is already decoded and covers it. A hero with
    // no picture (a library tile, a playlist) or one still loading (its BlurHash is translucent, or there is none) would
    // leave the outgoing picture showing through and then vanish in one frame when the fade ends, so it fades out.
    val incomingCovers = incomingArt != null && switch.image(incomingArt.ref) != null
    val outgoingAlpha = if (incomingCovers) 1f else 1f - fade
    Box(modifier.clearAndSetSemantics {}) {
        // One keyed loop at one call site: the picture that was incoming becomes the outgoing one of the next switch, and
        // keeping its slot is what stops a picture still loading from being dropped and loaded again (a BlurHash blink).
        listOfNotNull(outgoingArt, incomingArt).forEach { art ->
            key(art.ref) {
                SwitchedArt(art, account, switch, alpha = if (art === incomingArt) fade else outgoingAlpha) { firstArrived = art.ref }
            }
        }
        PictureShade(
            shade,
            incomingArt?.let {
                heroArtUrl(account, it.ref)
            },
            incomingCovers || firstArrived == incomingArt?.ref,
            background
        )
    }
}

/**
 * HOME-29: one picture of a switched hero, either half of the crossfade. It is the art the switch kept, drawn straight
 * from it with no request and no effect in between, else the ordinary [BackdropImage] path (BlurHash, then the
 * picture); [alpha] is the switch's fade for the incoming picture, and 1 for the outgoing one (1 - fade when no
 * decoded incoming picture covers it).
 */
@Composable
private fun SwitchedArt(art: BackdropArt, account: Account, switch: HeroSwitchState, alpha: Float, onLoaded: () -> Unit) {
    val held = switch.image(art.ref)
    if (held != null) {
        val context = LocalContext.current
        // Built once per held picture, so a frame of the fade doesn't build another one.
        val painter = remember(held) { held.asPainter(context) }
        Image(
            painter = painter,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = BackdropAlignment,
            alpha = alpha,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        // Not held (the first hero of a page, or a picture that failed or ran out of the switch's budget).
        BackdropImage(art, account, alpha = alpha, placeholder = true, onLoaded = onLoaded)
    }
}

internal const val BACKDROP_SETTLE_MILLIS = 300L

/** How long a change waits for its picture before fading through the BlurHash instead. */
internal const val BACKDROP_READY_MILLIS = 700L

/** How long the crossfade between the outgoing and incoming backdrop picture runs. */
internal const val BACKDROP_FADE_MILLIS = 450

/**
 * How long a HeroSwitch-driven backdrop waits for its picture: the switch already waited for the art, so the backdrop
 * only waits for it to come out of the cache.
 */
internal const val HERO_SWITCH_READY_MILLIS = 250L

/**
 * How long a HeroSwitch-driven backdrop crossfades: a HeroSwitch-driven hero has its art ready, so a short crossfade
 * keeps the picture with its title.
 */
internal val HERO_SWITCH_FADE_MILLIS = Motion.hero

private data class BackdropArt(val ref: ImageRef, val blurHash: String?)

@Composable
private fun BackdropImage(art: BackdropArt, account: Account, alpha: Float, placeholder: Boolean, onLoaded: () -> Unit) {
    val url = heroArtUrl(account, art.ref)
    val ready = rememberPictureInMemory(url)
    if (ready != null) {
        LaunchedEffect(ready) { onLoaded() }
        Image(
            ready,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = BackdropAlignment,
            alpha = alpha,
            modifier = Modifier.fillMaxSize()
        )
        return
    }
    val blur = rememberBlurHash(art.blurHash)
    // The picture's own load fade-in: 0 until it arrives, then a 300 ms ramp — except a picture that came straight from
    // the memory cache, which is shown at once (no ramp), so a crossfade isn't two ramps multiplied.
    val shown = remember { Animatable(0f) }
    // Set by the load listener: true when the picture arrived (with whether it came from the memory cache).
    var arrival by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(arrival) {
        when (arrival) {
            null -> Unit
            // A memory-cache hit has no fetch to wait out: show the picture at once so the crossfade is one ramp.
            true -> shown.snapTo(1f)
            false -> shown.animateTo(1f, tween(300))
        }
    }
    // Under art that is loaded and fully opaque the placeholder can't be seen, and drawing it anyway is one more
    // screen-sized blend every frame on a TV GPU that is already the bottleneck on Home (Part R, projector framestats).
    if (placeholder && blur != null && alpha > 0f && (shown.value < 1f || alpha < 1f)) {
        Image(blur, contentDescription = null, contentScale = ContentScale.Crop, alpha = .7f * alpha, modifier = Modifier.fillMaxSize())
    }
    AsyncImage(
        model = heroImageRequest(url),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alignment = BackdropAlignment,
        alpha = shown.value * alpha,
        onSuccess = { state ->
            arrival = state.result.dataSource == coil3.decode.DataSource.MEMORY_CACHE
            onLoaded()
        },
        modifier = Modifier.fillMaxSize()
    )
}

/**
 * Hero art loads as hardware bitmaps, Coil's default. Leg 188 tried ordinary bitmaps to stop a TV emulator renderer
 * crash and they did not stop it; on a device they cost twice: the pixels on the heap plus the texture the renderer
 * uploads and caches for every software bitmap it draws. On the rc42 projector (2 GB) Home grew from 147 to 347 MB PSS,
 * 90 MB of it graphics memory, while focus travelled (leg 190), and the low-memory killer took the app in the background.
 */
@Composable
internal fun heroImageRequest(url: String): ImageRequest {
    val context = LocalContext.current
    return remember(url) { ImageRequest.Builder(context).data(url).build() }
}

/** A logo cut to its drawing, at the size the server sent; one the page colour would swallow fails, and its name shows. */
internal fun logoRequest(context: android.content.Context, url: String, page: Color = DarkLook.page): ImageRequest.Builder =
    ImageRequest.Builder(context).data(url).size(coil3.size.Size.ORIGINAL).allowHardware(false).transformations(TrimLogo(page))

/** HOME-21: "S1 E1 · 2012 · 24m · TV-Y7 · ★ 6.4", without the end time, which [endsAtLabel] adds in its own style. */
internal fun heroFactsLine(facts: HeroFacts): String = listOfNotNull(
    facts.episodeCode,
    facts.year?.toString(),
    facts.runtime,
    facts.officialRating,
    facts.communityRating?.let(::communityRatingLabel)
).joinToString(" · ")

/** "Ends at 10:45 PM", or 22:45 when the device uses a 24-hour clock. */
@Composable
internal fun endsAtLabel(epochMillis: Long): String {
    val format = android.text.format.DateFormat.getTimeFormat(LocalContext.current)
    return tr("Ends at {time}", "time" to format.format(java.util.Date(epochMillis)))
}

/**
 * The title block a browse page's hero shows: the logo (or the name) standing on the bottom of its slot, the facts line and
 * a short summary; an episode's own name comes first and leaves its summary one line, so both fill the same height.
 *
 * With a [switch] the whole block comes up on the switch's [HeroSwitchState.fade] in colour alpha, so it rises with the
 * picture behind it rather than a frame or two ahead of it.
 */
@Composable
internal fun HeroTitleBlock(
    item: MediaItem,
    account: Account,
    modifier: Modifier = Modifier,
    nowEpochMillis: Long = System.currentTimeMillis(),
    summaryLines: Int = 2,
    /** The slot the logo or name stands in. */
    logoHeight: Dp = TvLook.homeLogo.maxHeight,
    subtitle: String? = null,
    /** One line of smaller title type, for large font scales where every dp of height goes to the shelves. */
    compact: Boolean = false,
    /** The line under the facts; Home passes homeHeroSummary, which falls back to genres (HOME-28). */
    summary: String? = heroSummary(item),
    /** How many lines a title without a logo may take; Home keeps one so the summary is never pushed out. */
    titleMaxLines: Int = 1,
    /** False hides the facts line (Home: a bare "TV-14" with nothing else, HOME-28). */
    showFacts: Boolean = true,
    /** True when the switch already loaded the logo, so the name starts hidden instead of flashing for a frame. */
    logoReady: Boolean = false,
    /** The hero switch this block follows; null draws it at rest. */
    switch: HeroSwitchState? = null
) {
    val fade = switch?.fade ?: 1f
    val facts = remember(item, nowEpochMillis / 60_000) { heroFacts(item, nowEpochMillis) }
    Column(modifier) {
        HeroLogoOrTitle(
            item,
            account,
            logoHeight,
            // The words keep to the left, clear of the picture, but a one-line title may run on past them: cut to their
            // width, "James Acaster: Make a Ne…" stopped with half the screen empty beside it.
            Modifier.testTag("home:hero:title").overhang(HERO_TITLE_OVERHANG),
            compact = compact,
            maxLines = titleMaxLines,
            logoReady = logoReady,
            switch = switch,
            fit = if (compact) null else TvLook.homeLogo
        )
        subtitle?.let {
            Text(
                it,
                style = MaterialTheme.typography.titleMedium,
                color = DarkLook.text.copy(alpha = fade),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp).overhang(HERO_TITLE_OVERHANG)
            )
        }
        // A title that was started says what is left of it, not how long it was from the beginning.
        val line = heroFactsLine(detailPillTimeLeft(item)?.let { facts.copy(runtime = it) } ?: facts)
        if (showFacts && line.isNotEmpty()) {
            Text(
                line,
                style = MaterialTheme.typography.bodyMedium,
                color = DarkLook.text.copy(alpha = fade),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = if (subtitle == null) 10.dp else 4.dp).testTag("home:hero:facts")
            )
        }
        summary?.takeIf { summaryLines > 0 }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = DarkLook.text.copy(alpha = fade),
                maxLines = if (subtitle == null) summaryLines else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = if (subtitle == null) 6.dp else 4.dp).testTag("home:hero:summary")
            )
        }
    }
}

/** How far past its block a hero title may run: 400 dp of words, 600 of title. */
private const val HERO_TITLE_OVERHANG = 1.5f

/** Measures with [factor] times the width offered and reports no more than was offered, so the content overhangs. */
private fun Modifier.overhang(factor: Float) = layout { measurable, constraints ->
    val wide = if (constraints.hasBoundedWidth) (constraints.maxWidth * factor).toInt() else constraints.maxWidth
    val placeable = measurable.measure(constraints.copy(maxWidth = wide))
    layout(placeable.width.coerceAtMost(constraints.maxWidth), placeable.height) { placeable.place(0, 0) }
}

/**
 * The logo image when the title has one; the name in display type until it loads or when it fails. Both stand on the
 * bottom of a slot [logoHeight] tall.
 *
 * With a [switch] the whole thing (logo or name) comes up on its fade; the logo is drawn straight from the art the
 * switch kept, so it is there in the frame the name would have been in, with no request of its own.
 */
@Composable
internal fun HeroLogoOrTitle(
    item: MediaItem,
    account: Account,
    logoHeight: Dp,
    modifier: Modifier = Modifier,
    title: String = if (item.type == "Episode") item.seriesName ?: item.name else item.name,
    compact: Boolean = false,
    maxLines: Int = 2,
    /** True when the switch already loaded the logo, so the name starts hidden instead of flashing for a frame. */
    logoReady: Boolean = false,
    /** The hero switch this title follows; null draws it at rest. */
    switch: HeroSwitchState? = null,
    /** How large a logo is; null fits it in the slot. */
    fit: LogoFit? = null
) {
    val logo = shownLogo(item)
    val fade = switch?.fade ?: 1f
    // The logo the switch already decoded: drawn straight from it, so it is there in the frame the name would have been.
    val held = logo?.let { switch?.image(it) }
    var logoShown by remember(logo) { mutableStateOf(logoReady) }
    Box(modifier.heightIn(min = logoHeight), contentAlignment = Alignment.BottomStart) {
        Text(
            title,
            style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.displaySmall,
            color = DarkLook.text.copy(alpha = fade),
            maxLines = if (compact) 1 else maxLines,
            overflow = TextOverflow.Ellipsis,
            // Show/hide of the name under its logo stays the 0/1 alpha it has always been (never a layer alpha).
            modifier = Modifier.alpha(if (logoShown || held != null) 0f else 1f).semantics { heading() }
        )
        if (logo != null) {
            HeroLogo(logo, account, fit?.within(logoHeight) ?: LogoFit(Float.MAX_VALUE, 420.dp, logoHeight, 0.dp), held, fade) {
                logoShown =
                    it
            }
        }
    }
}

/** A title's clear art at [fit]; [onShown] says whether there is one to see, so the name stands in for it. */
@Composable
internal fun HeroLogo(
    logo: ImageRef,
    account: Account,
    fit: LogoFit,
    held: coil3.Image? = null,
    fade: Float = 1f,
    onShown: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val painter = if (held != null) {
        // Built once per held logo, so a frame of the fade doesn't build another one.
        remember(held) { held.asPainter(context) }
    } else {
        rememberAsyncImagePainter(
            remember(logo) { logoRequest(context, heroArtUrl(account, logo)).build() },
            onSuccess = { onShown(true) },
            onError = { onShown(false) }
        ).also { it.state.collectAsState().value }
    }
    val drawn = painter.intrinsicSize
    if (!drawn.isSpecified || drawn.isEmpty()) return
    Image(
        painter = painter,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        alignment = Alignment.BottomStart,
        alpha = fade,
        modifier = Modifier.size(fit.sizeOf(drawn.width, drawn.height)).clearAndSetSemantics {}
    )
}

internal fun LogoFit.within(slot: Dp) = if (maxHeight <= slot) this else LogoFit(area, maxWidth, slot, minOf(minHeight, slot))
