package com.pereiranord.ilhadinamica.island.ui

import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import com.pereiranord.ilhadinamica.data.IslandStyle
import androidx.compose.ui.platform.LocalResources
import com.pereiranord.ilhadinamica.data.CollapsedMode
import com.pereiranord.ilhadinamica.data.Settings
import com.pereiranord.ilhadinamica.island.Environment
import com.pereiranord.ilhadinamica.island.IslandAlert
import com.pereiranord.ilhadinamica.island.IslandController
import com.pereiranord.ilhadinamica.island.IslandRuntime
import com.pereiranord.ilhadinamica.island.Ongoing
import com.pereiranord.ilhadinamica.util.AppLocale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlin.math.abs

/** Decides what the island shows, from the controller's state and the settings. */
fun resolveMode(
    ongoing: Map<String, Ongoing>,
    alert: IslandAlert?,
    expanded: Boolean,
    selected: Int,
    hiddenUntil: Long,
    env: Environment,
    look: IslandLook,
    replying: Boolean,
    ownPackage: String,
    short: Boolean = false,
    alertCompact: Boolean = false,
): IslandMode {
    val hidden = !Settings.enabled.get() ||
        hiddenUntil > System.currentTimeMillis() ||
        !env.screenOn ||
        (env.fullscreen && Settings.hideFullscreen.get()) ||
        (env.landscape && !Settings.rotateWithDevice.get()) ||
        (env.locked && !Settings.showOnLockscreen.get()) ||
        (env.foregroundPkg != null && env.foregroundPkg != ownPackage && env.foregroundPkg in Settings.hiddenInApps.get())
    if (hidden) return IslandMode.Hidden
    if (alert != null) return IslandMode.Alerting(alert, replying, compact = alertCompact && !replying)
    val list = IslandController.visibleOngoing(ongoing)
    if (list.isNotEmpty()) {
        val i = selected.coerceIn(0, list.size - 1)
        val primary = list[i]
        if (expanded) return IslandMode.Expanded(primary)
        val secondary = if (list.size > 1) list[(i + 1) % list.size] else null
        return IslandMode.Compact(primary, secondary, short = short && Settings.restingShort.get())
    }
    return if (look.collapsedMode == CollapsedMode.HIDDEN) IslandMode.Hidden else IslandMode.Idle
}

fun <T> islandSpring(look: IslandLook): AnimationSpec<T> =
    if (look.reduceMotion) tween(140)
    else spring(dampingRatio = look.motion.dampingRatio, stiffness = look.motion.stiffness * look.speed * look.speed)

/** Content of the main island window. */
@Composable
fun MainIslandHost() {
    val base = LocalContext.current
    val ctx = remember { AppLocale.wrap(base) }
    CompositionLocalProvider(LocalContext provides ctx, LocalResources provides ctx.resources) {
        MainIslandBody()
    }
}

@Composable
private fun MainIslandBody() {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val cfg = LocalConfiguration.current
    val ongoing by IslandController.ongoing.collectAsState()
    val alert by IslandController.alert.collectAsState()
    val expanded by IslandController.expanded.collectAsState()
    val selected by IslandController.selected.collectAsState()
    val hiddenUntil by IslandController.hiddenUntil.collectAsState()
    val env by IslandController.env.collectAsState()
    val version by IslandController.settingsVersion.collectAsState()
    val replying = IslandRuntime.replying.value
    val short by IslandController.short.collectAsState()
    val alertCompact by IslandController.alertCompact.collectAsState()
    @Suppress("UNUSED_VARIABLE") val dismissed by IslandController.dismissed.collectAsState()
    val look = remember(version) { IslandLook.read(ctx) }
    val economy = IslandController.economyActive(env)

    val mode = resolveMode(ongoing, alert, expanded, selected, hiddenUntil, env, look, replying, ctx.packageName, short, alertCompact)
    val modeName = mode::class.simpleName ?: "?"
    LaunchedEffect(modeName) {
        IslandRuntime.lastMode = modeName
        com.pereiranord.ilhadinamica.util.Diag.log("ilha: $modeName" + if (mode is IslandMode.Hidden) " (" + hiddenReason(env, hiddenUntil) + ")" else "")
    }
    val landscape = env.landscape
    val screenW = cfg.screenWidthDp.toFloat()
    val target = IslandGeometry.target(mode, look, screenW).let { if (landscape) it.copy(top = 6f) else it }

    val w = remember { Animatable(target.w) }
    val h = remember { Animatable(target.h) }
    val c = remember { Animatable(target.corner) }
    val top = remember { Animatable(target.top) }
    val window = IslandRuntime.mainWindow
    val view = LocalView.current
    // Real glass needs what is behind the island, and Android shows other apps' pixels to nobody: only the
    // system can blur them behind a window ("cross-window blur", Android 12+ where the maker enabled it).
    // The blur covers the whole window, so it is used while the island is still and the window is exactly its
    // size; while the island moves, the glass turns denser for a moment instead.
    val canBlur = look.style == IslandStyle.GLASS && look.glassBlur > 0f && !economy &&
        mode !is IslandMode.Idle && mode !is IslandMode.Hidden && window?.crossWindowBlur == true &&
        (!IslandRuntime.split || IslandRuntime.touchWindow != null)
    /** 1 = dense glass (no blur behind), 0 = clear glass over the system blur. */
    val density01 = remember { Animatable(1f) }
    val blurred = remember { androidx.compose.runtime.mutableStateOf(false) }

    // The window is resized once when the target changes (to a frame that holds the whole movement, spring
    // overshoot included) and once when the animation settles (to the exact island, so touches around it reach
    // the apps below). In between, the island moves inside the window on Compose's own frame clock: smooth,
    // at the screen's full refresh rate, instead of asking the window manager for a new window every frame.
    val split = IslandRuntime.split
    val touchWin = IslandRuntime.touchWindow
    /** The window whose background blurs what is behind the island: the touch window when split. */
    val blurWin = if (split) touchWin else window
    val drawFrame = remember { IntArray(2) } // width, height of the drawing window when split

    LaunchedEffect(target, look, landscape, window, canBlur) {
        val spec = islandSpring<Float>(look)
        with(density) {
            val dx = if (landscape) 0 else look.offsetX.dp.roundToPx()
            IslandRuntime.mainWidth.floatValue = target.w
            IslandRuntime.mainCenterPx.floatValue = cfg.screenWidthDp.dp.toPx() / 2f + dx
            IslandRuntime.mainTopPx.floatValue = target.top.dp.toPx()
            val moving = abs(w.value - target.w) > 0.5f || abs(h.value - target.h) > 0.5f ||
                abs(top.value - target.top) > 0.5f || abs(c.value - target.corner) > 0.5f
            val shown = target.w > 0.5f && target.h > 0.5f
            val tTop = target.top.coerceAtLeast(0f).dp.roundToPx()
            val tW = target.w.dp.roundToPx()
            val tH = target.h.coerceAtLeast(1f).dp.roundToPx()
            if (split) {
                // the drawing window spans the screen width and grows when something taller comes; it is never
                // resized for an animation, so the island moves on Compose's clock alone
                val sw = cfg.screenWidthDp.dp.roundToPx()
                val need = maxOf(maxOf(top.value + h.value, target.top + target.h) + abs(h.value - target.h) * 0.3f + 32f, 300f).dp.roundToPx()
                if (drawFrame[0] != sw || need > drawFrame[1]) {
                    drawFrame[0] = sw
                    drawFrame[1] = maxOf(need, drawFrame[1].takeIf { drawFrame[0] == sw } ?: 0)
                    window?.setFrame(dx, 0, sw, drawFrame[1])
                }
                window?.setVisible(true)
            }
            if (moving) {
                if (blurred.value) {
                    density01.animateTo(1f, tween(80))
                    blurWin?.setBackground(0, 0f, 0)
                    blurred.value = false
                }
                if (split) {
                    touchWin?.setFrame(dx, tTop, tW, tH)
                    touchWin?.setVisible(shown)
                } else {
                    val fw = maxOf(w.value, target.w) + abs(w.value - target.w) * 0.3f + 24f
                    val fb = maxOf(top.value + h.value, target.top + target.h) + abs(h.value - target.h) * 0.3f + 24f
                    window?.setVisible(true)
                    window?.setFrame(dx, 0, fw.dp.roundToPx(), fb.dp.roundToPx(), animating = true)
                }
                coroutineScope {
                    launch { w.animateTo(target.w, spec) }
                    launch { h.animateTo(target.h, spec) }
                    launch { c.animateTo(target.corner, spec) }
                    launch { top.animateTo(target.top, spec) }
                }
            }
            // settled: the touch area is exactly the island (touches around it reach the apps below)
            val frameWin = if (split) touchWin else window
            frameWin?.setFrame(dx, tTop, tW, tH)
            frameWin?.setVisible(shown)
            if (canBlur && shown) {
                blurWin?.setBackground(0, target.corner.dp.toPx(), look.glassBlur.dp.roundToPx())
                blurred.value = true
                density01.animateTo(0f, tween(260))
            } else {
                if (blurred.value) blurWin?.setBackground(0, 0f, 0)
                blurred.value = false
                density01.snapTo(1f)
            }
        }
    }

    val loc = remember { IntArray(2) }
    IslandView(
        mode = mode,
        look = look,
        env = env,
        target = target,
        corner = { c.value },
        economy = economy,
        callbacks = IslandRuntime.callbacks,
        glassDensity = { density01.value },
        modifier = Modifier.layout { measurable, constraints ->
            val wp = w.value.coerceAtLeast(0f).dp.roundToPx()
            val hp = h.value.coerceAtLeast(0f).dp.roundToPx()
            val p = measurable.measure(Constraints.fixed(wp, hp))
            // placed against where the window really is on screen right now (it moves when it is resized)
            view.getLocationOnScreen(loc)
            layout(constraints.maxWidth, constraints.maxHeight) {
                p.place((constraints.maxWidth - wp) / 2, top.value.coerceAtLeast(0f).dp.roundToPx() - loc[1])
            }
        },
    )
}

/** Content of the small bubble window next to the island (a second ongoing activity). */
@Composable
fun BubbleHost() {
    val base = LocalContext.current
    val ctx = remember { AppLocale.wrap(base) }
    CompositionLocalProvider(LocalContext provides ctx, LocalResources provides ctx.resources) {
        BubbleBody()
    }
}

@Composable
private fun BubbleBody() {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val ongoing by IslandController.ongoing.collectAsState()
    val alert by IslandController.alert.collectAsState()
    val expanded by IslandController.expanded.collectAsState()
    val selected by IslandController.selected.collectAsState()
    val hiddenUntil by IslandController.hiddenUntil.collectAsState()
    val env by IslandController.env.collectAsState()
    val version by IslandController.settingsVersion.collectAsState()
    val short by IslandController.short.collectAsState()
    @Suppress("UNUSED_VARIABLE") val dismissed by IslandController.dismissed.collectAsState()
    val look = remember(version) { IslandLook.read(ctx) }
    val economy = IslandController.economyActive(env)
    val mode = resolveMode(ongoing, alert, expanded, selected, hiddenUntil, env, look, false, ctx.packageName, short)
    val secondary = (mode as? IslandMode.Compact)?.secondary?.takeIf { look.sideBubbles }
    val size = IslandGeometry.compactHeight(look)
    val shownItem = remember { androidx.compose.runtime.mutableStateOf<Ongoing?>(null) }
    if (secondary != null) shownItem.value = secondary

    val scale = remember { Animatable(0f) }
    LaunchedEffect(secondary != null) { scale.animateTo(if (secondary != null) 1f else 0f, islandSpring(look)) }

    val window = IslandRuntime.bubbleWindow
    val cfg = LocalConfiguration.current
    // the bubble window keeps its full size and only moves when the island's target changes;
    // the pop in and out is a scale inside it
    LaunchedEffect(window) {
        snapshotFlow {
            listOf(IslandRuntime.mainWidth.floatValue, IslandRuntime.mainCenterPx.floatValue, IslandRuntime.mainTopPx.floatValue, if (scale.value > 0.01f) 1f else 0f)
        }.collect { (mw, mc, mt, vis) ->
            val win = window ?: return@collect
            with(density) {
                val d = size.dp.roundToPx()
                val dx = (mc - cfg.screenWidthDp.dp.toPx() / 2f + (mw / 2f + 8f + size / 2f).dp.toPx()).toInt()
                win.setFrame(dx, mt.toInt(), d, d)
                win.setVisible(vis > 0f)
            }
        }
    }

    val item = shownItem.value ?: return
    IslandView(
        mode = IslandMode.Compact(item, null),
        look = look,
        env = env,
        target = Geo(size, size, size / 2, 0f),
        corner = { size / 2 },
        economy = true,
        callbacks = object : IslandCallbacks {
            override fun tap(mode: IslandMode) { IslandController.nextCard() }
            override fun longPress(mode: IslandMode) = IslandRuntime.callbacks.longPress(IslandMode.Compact(item, null))
        },
        bubble = true,
        modifier = Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value; alpha = scale.value.coerceIn(0f, 1f) },
    )
}

/** Why the island is hidden right now, for the diagnostics screen. */
fun hiddenReason(env: Environment, hiddenUntil: Long): String = buildList {
    if (!Settings.enabled.get()) add("desligada")
    if (hiddenUntil > System.currentTimeMillis()) add("escondida por gesto")
    if (!env.screenOn) add("tela apagada")
    if (env.fullscreen && Settings.hideFullscreen.get()) add("tela cheia")
    if (env.landscape && !Settings.rotateWithDevice.get()) add("horizontal")
    if (env.locked && !Settings.showOnLockscreen.get()) add("bloqueado")
    if (env.foregroundPkg != null && env.foregroundPkg in Settings.hiddenInApps.get()) add("app escondido: ${env.foregroundPkg}")
    if (Settings.collapsedMode.get() == CollapsedMode.HIDDEN) add("modo parada = escondida")
}.joinToString(", ").ifEmpty { "nada" }
