package com.doze.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred

/** The mark is a tilted capsule - the tilt is part of the identity. */
private const val CAPSULE_TILT = -25f

/**
 * The Doze mark: a tilted two-tone capsule ("a dose"), split at its seam into a
 * bright half and a deep half. Used by the onboarding boundary and the splash
 * (and mirrored by the launcher icon).
 */
@Composable
fun DozeMark(modifier: Modifier = Modifier, size: Dp = 56.dp) {
    val bright = MaterialTheme.colorScheme.primary
    val deep = MaterialTheme.colorScheme.primaryContainer
    Canvas(modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val halfW = this.size.width * 0.17f
        val halfH = this.size.height * 0.36f
        val seam = this.size.height * 0.018f
        rotate(CAPSULE_TILT, Offset(cx, cy)) {
            drawCapsuleHalf(bright, cx, cy, halfW, halfH, seam, top = true)
            drawCapsuleHalf(deep, cx, cy, halfW, halfH, seam, top = false)
        }
    }
}

/**
 * Brand splash: the capsule spins once, then splits open (one quick sequence, no
 * waiting loop) and holds split with a soft light between the halves until [visible]
 * turns false - then the two cut halves tear apart along the pill axis, carrying the
 * slanted splash halves with them, Netflix-style, revealing the app underneath.
 */
@Composable
fun DozeSplash(visible: Boolean, modifier: Modifier = Modifier) {
    val background = MaterialTheme.colorScheme.background
    val bright = MaterialTheme.colorScheme.primary
    val deep = MaterialTheme.colorScheme.primaryContainer
    // Intro: one full spin (0..1), then the split (0..1).
    val spin = remember { Animatable(0f) }
    val open = remember { Animatable(0f) }
    // 0 = splash on screen, 1 = the two halves have slid away.
    val exit = remember { Animatable(0f) }
    var finished by remember { mutableStateOf(false) }
    // The tear never cuts the intro off - it waits for spin + split to finish.
    val intro = remember { CompletableDeferred<Unit>() }
    LaunchedEffect(Unit) {
        // A cold start draws its first frame ~1s after composition: start the intro
        // from that frame, otherwise the spin is already half over when first seen.
        withFrameNanos { }
        // One smooth full turn: gentle acceleration, long deceleration, then the split.
        spin.animateTo(
            1f,
            tween(1100, easing = CubicBezierEasing(0.35f, 0f, 0.15f, 1f)),
        )
        open.animateTo(1f, tween(400, easing = FastOutSlowInEasing))
        intro.complete(Unit)
    }
    LaunchedEffect(visible) {
        if (!visible) {
            intro.await()
            // Long ease-in-out tail: the halves start gently, glide, and settle off screen.
            exit.animateTo(1f, tween(1000, easing = CubicBezierEasing(0.22f, 0f, 0.18f, 1f)))
            finished = true
        }
    }
    if (finished) return

    Canvas(modifier.fillMaxSize().blockTouchesBehind()) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        // Fixed dp size (like DozeMark at 150dp), not a fraction of the screen.
        val halfW = 16.5.dp.toPx()
        val halfH = 36.dp.toPx()
        val seam = 1.8.dp.toPx()
        // Just enough to clear the screen: a shorter travel reads as a slower glide.
        val slice = this.size.maxDimension * 0.75f * exit.value
        // Once the tear starts the pill counts as fully open (the spin has finished
        // long before the splash can leave, so the two seams always align).
        val openAmount = maxOf(open.value, exit.value)
        val pillTravel = 12.dp.toPx() * openAmount + slice
        rotate(CAPSULE_TILT, Offset(cx, cy)) {
            // The splash background is cut at the same seam; the halves slide apart
            // along the pill axis so the pill tearing open IS the screen transition.
            val big = this.size.maxDimension * 2f
            translate(top = -slice) {
                drawRect(
                    color = background,
                    topLeft = Offset(-big, cy - big),
                    size = Size(this.size.width + big * 2, big),
                )
            }
            translate(top = slice) {
                drawRect(
                    color = background,
                    topLeft = Offset(-big, cy),
                    size = Size(this.size.width + big * 2, big),
                )
            }
        }
        // The pill spins on its own before splitting; after the full turn it is
        // aligned with the splash seam again.
        rotate(CAPSULE_TILT + spin.value * 360f, Offset(cx, cy)) {
            // Light escaping from the opened capsule (only while it is just the loader).
            if (exit.value < 0.05f && open.value > 0.01f) {
                val glowRadius = halfW * (2.2f + open.value)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(bright.copy(alpha = 0.45f * open.value), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = glowRadius,
                    ),
                    radius = glowRadius,
                    center = Offset(cx, cy),
                )
            }
            drawCapsuleHalf(bright, cx, cy, halfW, halfH, seam, top = true, offsetY = pillTravel)
            drawCapsuleHalf(deep, cx, cy, halfW, halfH, seam, top = false, offsetY = pillTravel)
        }
    }
}

/**
 * One half of the capsule: the full rounded rect clipped at the seam, optionally
 * shifted away from the seam along the pill's long axis ([offsetY]). The clip moves
 * with the half, so it always stays a flat-cut half-pill - never a full capsule.
 */
private fun DrawScope.drawCapsuleHalf(
    color: Color,
    cx: Float,
    cy: Float,
    halfW: Float,
    halfH: Float,
    seam: Float,
    top: Boolean,
    offsetY: Float = 0f,
) {
    val topLeft = Offset(cx - halfW, cy - halfH)
    val capsuleSize = Size(halfW * 2, halfH * 2)
    val corner = CornerRadius(halfW)
    if (top) {
        translate(top = -offsetY) {
            clipRect(bottom = cy - seam) { drawRoundRect(color, topLeft, capsuleSize, corner) }
        }
    } else {
        translate(top = offsetY) {
            clipRect(top = cy + seam) { drawRoundRect(color, topLeft, capsuleSize, corner) }
        }
    }
}
