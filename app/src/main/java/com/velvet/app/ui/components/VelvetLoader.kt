package com.velvet.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.velvet.app.R
import kotlinx.coroutines.delay
import kotlin.math.cos

/** Velvet brand colours, taken from velvet-splash-simple.html and velvet-icon.svg. */
private val VelvetPink = Color(0xFFD4267D)
private val VelvetPurple = Color(0xFF7B2FF7)
private val VelvetSplashTop = Color(0xFF1A0A2B)
private val VelvetSplashBottom = Color(0xFF0B0314)
private val VelvetSplashText = Color(0xFFF7ECFF)

/** How long the loading screen runs before it fades out (same 3 seconds as the web splash). */
const val SPLASH_MS = 3000L
private const val SPLASH_FADE_MS = 600

/** Same curve as the web progress bar: scaleX = (1 - cos(pi * t)) / 2. */
private val SplashProgressEasing = Easing { t -> ((1.0 - cos(Math.PI * t)) / 2.0).toFloat() }

/** Soft ease-in-out for the icon flip (CSS ease-in-out). */
private val FlipEasing = Easing { t -> ((1.0 - cos(Math.PI * t)) / 2.0).toFloat() }

/**
 * The Velvet mark: a rounded square with the pink-to-purple gradient and the
 * white music note - the same design as the launcher icon (velvet-icon.svg).
 * Used by onboarding and the loading screen.
 */
@Composable
fun VelvetMark(modifier: Modifier = Modifier, size: Dp = 56.dp) {
    val shape = RoundedCornerShape(size * 0.25f)
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = size * 0.18f,
                shape = shape,
                ambientColor = VelvetPink.copy(alpha = 0.55f),
                spotColor = VelvetPurple.copy(alpha = 0.45f),
            )
            .clip(shape)
            .background(Brush.linearGradient(listOf(VelvetPink, VelvetPurple))),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.velvet_note),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(0.48f),
        )
    }
}

/** The 96dp Velvet icon flipping once every 2 seconds around its vertical axis. */
@Composable
private fun FlipIcon(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "velvetFlip")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = FlipEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "flipAngle",
    )
    // Two faces like the web splash: the back face takes over past 90 degrees so
    // the note is never seen mirrored.
    val frontVisible = angle <= 90f || angle >= 270f
    Box(modifier = modifier.size(96.dp)) {
        if (frontVisible) {
            VelvetMark(
                modifier = Modifier.graphicsLayer { rotationY = angle },
                size = 96.dp,
            )
        } else {
            VelvetMark(
                modifier = Modifier.graphicsLayer { rotationY = angle - 180f },
                size = 96.dp,
            )
        }
    }
}

/**
 * Brand loading screen, a native copy of velvet-splash-simple.html: dark purple
 * gradient with a pink glow, the Velvet icon flipping in 3D, the VELVET word
 * fading up, and a 3 second progress bar. It holds until [visible] turns false,
 * then fades out over 0.6 s to reveal the app underneath.
 */
@Composable
fun VelvetSplash(visible: Boolean, modifier: Modifier = Modifier) {
    var finished by remember { mutableStateOf(false) }
    val fade = remember { Animatable(1f) }
    val nameIn = remember { Animatable(0f) }
    val barIn = remember { Animatable(0f) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        progress.animateTo(1f, tween(SPLASH_MS.toInt(), easing = SplashProgressEasing))
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        delay(300)
        nameIn.animateTo(1f, tween(700))
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        delay(500)
        barIn.animateTo(1f, tween(700))
    }
    LaunchedEffect(visible) {
        if (!visible) {
            fade.animateTo(0f, tween(SPLASH_FADE_MS, easing = LinearEasing))
            finished = true
        }
    }
    if (finished) return

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fade.value }
            .blockTouchesBehind()
            .drawBehind {
                // Bottom colour, then the lighter top fading into it, then the pink glow.
                drawRect(VelvetSplashBottom)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(VelvetSplashTop, VelvetSplashBottom),
                        startY = 0f,
                        endY = size.height * 0.7f,
                    ),
                    size = Size(size.width, size.height * 0.7f),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(VelvetPink.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(size.width / 2f, size.height * 0.4f),
                        radius = size.width * 0.5f,
                    ),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FlipIcon()
            Spacer(Modifier.height(40.dp))
            Text(
                text = "VELVET",
                color = VelvetSplashText,
                fontSize = 22.sp,
                fontWeight = FontWeight.Light,
                letterSpacing = 0.5.em,
                modifier = Modifier
                    // Left padding balances the trailing letter spacing, so it stays centred.
                    .padding(start = 11.dp)
                    .graphicsLayer {
                        alpha = nameIn.value
                        translationY = (1f - nameIn.value) * 8.dp.toPx()
                    },
            )
            Spacer(Modifier.height(26.dp))
            Box(
                modifier = Modifier
                    .width(140.dp)
                    .height(2.dp)
                    .graphicsLayer {
                        alpha = barIn.value
                        translationY = (1f - barIn.value) * 8.dp.toPx()
                    }
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.10f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            scaleX = progress.value
                        }
                        .background(Brush.horizontalGradient(listOf(VelvetPink, VelvetPurple))),
                )
            }
        }
    }
}
