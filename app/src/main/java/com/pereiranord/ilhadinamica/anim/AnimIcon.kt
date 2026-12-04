package com.pereiranord.ilhadinamica.anim

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import com.airbnb.lottie.LottieProperty
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition
import com.airbnb.lottie.compose.rememberLottieDynamicProperties
import com.airbnb.lottie.compose.rememberLottieDynamicProperty

/**
 * The animation chosen for [slot], or [icon] when there is none (or while it loads).
 * [loop] repeats it; otherwise it plays once and rests on the last frame.
 */
@Composable
fun AnimIcon(slot: String?, icon: ImageVector?, tint: Color, size: Dp, iconSize: Dp = size, loop: Boolean = false, modifier: Modifier = Modifier) {
    val v by AnimPack.version.collectAsState()
    val file = remember(slot, v) { slot?.let { AnimPack.fileFor(it) } }
    if (file == null) {
        if (icon != null) Icon(icon, null, modifier.size(iconSize), tint = tint)
        return
    }
    val reverse = remember(slot, v) { slot?.let { AnimPack.reversed(it) } ?: false }
    LottieFile(file, tint.takeIf { AnimPack.tint.get() }, size, loop && AnimPack.loop.get(), reverse, modifier) {
        if (icon != null) Icon(icon, null, Modifier.size(iconSize), tint = tint)
    }
}

/** Plays one Lottie file from the phone, tinted with [tint] when given. Shows [placeholder] while it loads. */
@Composable
fun LottieFile(path: String, tint: Color?, size: Dp, loop: Boolean, reverse: Boolean = false, modifier: Modifier = Modifier, placeholder: @Composable () -> Unit = {}) {
    val result = rememberLottieComposition(LottieCompositionSpec.File(path))
    val composition = result.value
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        if (composition == null) {
            placeholder()
            return@Box
        }
        val progress by animateLottieCompositionAsState(
            composition,
            iterations = if (loop) LottieConstants.IterateForever else 1,
            speed = if (reverse) -1f else 1f,
        )
        val props = if (tint != null) {
            val argb = tint.toArgb()
            rememberLottieDynamicProperties(
                rememberLottieDynamicProperty(LottieProperty.COLOR, argb, "**"),
                rememberLottieDynamicProperty(LottieProperty.STROKE_COLOR, argb, "**"),
            )
        } else null
        LottieAnimation(composition, { progress }, Modifier.size(size), dynamicProperties = props)
    }
}
