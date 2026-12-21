package com.velvet.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.velvet.app.ui.components.MusicNoteIcon
import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.YouTube
import com.velvet.core.classifiedKind
import com.velvet.core.highResArtworkUrl

/** Artist facts shown under the Now Playing controls (scroll down to see them). */
private data class ArtistAbout(
    val name: String,
    val audience: String,
    val imageUrl: String?,
    val bio: String,
    val browseId: String,
)

/**
 * "About the artist" card for the song that is playing: photo, monthly audience, bio
 * (from the artist's YouTube Music page, the same sheet the artist screen uses) and a
 * "View artist" action. Loads when the song changes; shows nothing when the artist has
 * no page. White-on-gradient styling to match the Now Playing screen.
 */
@Composable
internal fun ArtistInfoSection(
    youTube: YouTube?,
    artistName: String,
    artistBrowseId: String?,
    fallbackImageUrl: String?,
    onOpenArtist: ((SongItem) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var about by remember { mutableStateOf<ArtistAbout?>(null) }
    var expanded by remember { mutableStateOf(false) }

    LaunchedEffect(youTube, artistName, artistBrowseId) {
        expanded = false
        about = null
        if (youTube == null) return@LaunchedEffect
        if (artistName.isBlank() && artistBrowseId.isNullOrBlank()) return@LaunchedEffect
        about = runCatching { loadArtistAbout(youTube, artistName, artistBrowseId) }.getOrNull()
    }

    val info = about ?: return
    val image = highResArtworkUrl(info.imageUrl) ?: info.imageUrl ?: fallbackImageUrl

    Column(modifier = modifier.fillMaxWidth().padding(top = 20.dp)) {
        Text(
            text = "ABOUT THE ARTIST",
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFC4B5FD),
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1A1230)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!image.isNullOrBlank()) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(image).crossfade(true).build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(72.dp),
                        )
                    } else {
                        androidx.compose.material3.Icon(
                            imageVector = MusicNoteIcon,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.5f),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = info.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (info.audience.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = info.audience,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFC4B5FD),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (info.bio.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = info.bio,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.8f),
                    maxLines = if (expanded) Int.MAX_VALUE else 5,
                    overflow = TextOverflow.Ellipsis,
                )
                val longBio = info.bio.length > 260
                if (longBio) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.padding(top = 0.dp),
                    ) {
                        Text(
                            text = if (expanded) "Show less" else "Show more",
                            color = Color(0xFFC4B5FD),
                        )
                    }
                }
            }
            if (onOpenArtist != null && info.browseId.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                val artistItem = SongItem(
                    id = "",
                    title = info.name,
                    thumbnailUrl = info.imageUrl,
                    browseId = info.browseId,
                    kind = ItemKind.ARTIST,
                )
                TextButton(onClick = { onOpenArtist(artistItem) }) {
                    Text("View artist", color = Color.White)
                }
            }
        }
    }
}

/** Load the artist header + bio; searches for the artist card when no browseId is known. */
private suspend fun loadArtistAbout(
    youTube: YouTube,
    artistName: String,
    artistBrowseId: String?,
): ArtistAbout? {
    var id = artistBrowseId?.takeIf { it.isNotBlank() }
    if (id == null && artistName.isNotBlank()) {
        id = runCatching {
            youTube.search(artistName).firstOrNull {
                it.classifiedKind == ItemKind.ARTIST && it.browseId?.startsWith("UC") == true
            }?.browseId
        }.getOrNull()
    }
    if (id.isNullOrBlank()) return null
    val page = youTube.browsePage(id)
    val header = page.header
    val name = header?.title?.takeIf { it.isNotBlank() } ?: artistName
    if (name.isBlank()) return null
    return ArtistAbout(
        name = name,
        audience = header?.subtitle?.trim().orEmpty(),
        imageUrl = header?.thumbnailUrl,
        bio = page.description.trim(),
        browseId = id,
    )
}
