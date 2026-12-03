package com.nx.android.core.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * The aurora background: the whole app's ground, animated.
 *
 * A violet-indigo base (#12122B up top, #0A0A1E below) with two big, faint radial glows —
 * cyan at the top right, violet at the bottom left — that drift slowly, each on its own
 * cycle and phase, like the northern lights over the mockup. Nothing else on screen moves
 * because of this: the background is one layer behind the content, in the root Box.
 *
 * Cheap by design: the three brushes are made once (remember) and never rebuilt, and the
 * animation only moves the two glow layers through graphicsLayer (translationX/Y in the
 * draw phase) — no layout passes, no blur per frame, no recomposition of the content
 * above. If it ever feels slow on a weak phone, slow the cycles down or stop the
 * transition and the background falls back to the still base gradient.
 */
@Composable
fun AuroraBackground(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "aurora")
    // Four drifts, each its own duration and phase, so the two glows never move in step.
    val cyanDx by transition.animateFloat(
        initialValue = -0.8f, targetValue = 0.8f,
        animationSpec = infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Reverse),
        label = "auroraCyanDx",
    )
    val cyanDy by transition.animateFloat(
        initialValue = 0.6f, targetValue = -0.6f,
        animationSpec = infiniteRepeatable(tween(31000, easing = LinearEasing), RepeatMode.Reverse),
        label = "auroraCyanDy",
    )
    val violetDx by transition.animateFloat(
        initialValue = 0.6f, targetValue = -0.6f,
        animationSpec = infiniteRepeatable(tween(34000, easing = LinearEasing), RepeatMode.Reverse),
        label = "auroraVioletDx",
    )
    val violetDy by transition.animateFloat(
        initialValue = -0.7f, targetValue = 0.7f,
        animationSpec = infiniteRepeatable(tween(29000, easing = LinearEasing), RepeatMode.Reverse),
        label = "auroraVioletDy",
    )
    // Made once: a radial brush with no fixed center or radius follows its own bounds.
    val base = remember { Brush.verticalGradient(listOf(Color(0xFF12122B), Color(0xFF0A0A1E))) }
    val cyan = remember {
        Brush.radialGradient(listOf(NxPalette.AuroraCyan.copy(alpha = 0.16f), Color.Transparent))
    }
    val violet = remember {
        Brush.radialGradient(listOf(NxPalette.AuroraViolet.copy(alpha = 0.14f), Color.Transparent))
    }
    Box(modifier.background(base)) {
        // Cyan glow, top right: three quarters of the screen, nudged off the corner.
        Box(
            Modifier
                .fillMaxSize(0.75f)
                .align(Alignment.TopEnd)
                .offset(x = 48.dp, y = (-72).dp)
                .graphicsLayer {
                    translationX = cyanDx * size.width * 0.04f
                    translationY = cyanDy * size.height * 0.04f
                }
                .background(cyan)
        )
        // Violet glow, bottom left: a little larger, nudged off the corner the other way.
        Box(
            Modifier
                .fillMaxSize(0.8f)
                .align(Alignment.BottomStart)
                .offset(x = (-56).dp, y = 80.dp)
                .graphicsLayer {
                    translationX = violetDx * size.width * 0.04f
                    translationY = violetDy * size.height * 0.04f
                }
                .background(violet)
        )
    }
}
