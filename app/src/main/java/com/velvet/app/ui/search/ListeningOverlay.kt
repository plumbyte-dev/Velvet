package com.velvet.app.ui.search

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.velvet.app.BuildConfig
import com.velvet.app.data.SongIdentifier
import com.velvet.app.ui.components.MicIcon
import com.velvet.app.ui.components.blockTouchesBehind

/**
 * "What's playing?" overlay: records a short clip from the mic, asks the recognition
 * service, and hands the match back as a search query. Dismissing cancels the capture.
 */
@Composable
fun ListeningOverlay(
    onClose: () -> Unit,
    onIdentified: (query: String) -> Unit,
) {
    val context = LocalContext.current
    val identifier = remember { SongIdentifier(context) }
    var listening by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }

    // The search field keeps focus when the mic is tapped - drop it so the
    // keyboard closes while we listen.
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(Unit) {
        keyboard?.hide()
        focusManager.clearFocus()
    }

    LaunchedEffect(Unit) {
        when (val result = identifier.identify()) {
            is SongIdentifier.Result.Found ->
                onIdentified("${result.match.artist} ${result.match.title}")
            SongIdentifier.Result.NoMatch -> {
                listening = false
                message = "Didn't recognize that.\nTry again closer to the music."
            }
            SongIdentifier.Result.Error -> {
                listening = false
                message = "Couldn't listen.\nCheck the microphone permission and your connection."
            }
        }
    }

    val primary = MaterialTheme.colorScheme.primary
    val transition = rememberInfiniteTransition(label = "listening")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse",
    )

    Box(
        modifier = Modifier.fillMaxSize()
            .blockTouchesBehind()
            .background(Color.Black.copy(alpha = 0.92f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(28.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(200.dp)) {
                if (listening) {
                    Canvas(Modifier.fillMaxSize()) {
                        listOf(pulse, (pulse + 0.5f) % 1f).forEach { t ->
                            drawCircle(
                                color = primary.copy(alpha = (1f - t) * 0.45f),
                                radius = size.minDimension * (0.22f + 0.28f * t),
                                style = Stroke(width = 2.dp.toPx()),
                                center = Offset(size.width / 2f, size.height / 2f),
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier.size(84.dp)
                        .background(primary.copy(alpha = 0.18f), androidx.compose.foundation.shape.CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        MicIcon,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(38.dp),
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = if (listening) "Listening…" else message.orEmpty(),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            if (listening) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Play music nearby",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(24.dp))
            TextButton(onClick = onClose) {
                Text(if (listening) "Cancel" else "Close")
            }
        }
    }
}
