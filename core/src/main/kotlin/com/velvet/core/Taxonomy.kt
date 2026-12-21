package com.velvet.core

/**
 * Music-only taxonomy (A1): every catalogue row is classified into exactly one [ItemKind] from the
 * raw signals the parser captures (watch-endpoint `musicVideoType`, subtitle type label, destination
 * browseId/pageType, badges). Two gates sit on top:
 *  - playable: a SONG with a videoId can be played now ([isPlayableSong]);
 *  - recommendable per surface ([isRecommendableOn]): Home/QuickPicks/Search-All/Radio show Songs
 *    only; Album/Artist/Playlist catalogue rows appear only in their search tabs
 *    ([Surface.SEARCH_TAB] + [filterCatalogItems]). MusicVideo/Podcast/Episode/Video/Live/Unknown
 *    are hidden on every default surface.
 * Server search-filter params were probed 2026-12-15 and still returned mixed kinds, so the client
 * classifier remains the gate (see docs/API_INNERTUBE.md, ADR-014). Pure Kotlin; unit-tested.
 */
enum class ItemKind { SONG, MUSIC_VIDEO, ALBUM, SINGLE, EP, ARTIST, PLAYLIST, PODCAST, EPISODE, VIDEO, LIVE, UNKNOWN }

/** Surfaces that apply the recommendable allowlist. */
enum class Surface { HOME, QUICK_PICKS, SEARCH_ALL, RADIO, SEARCH_TAB }

/** Kinds shown in search catalogue tabs (Songs plus album/artist/playlist rows). */
val SEARCH_TAB_KINDS: Set<ItemKind> = setOf(
    ItemKind.SONG, ItemKind.ALBUM, ItemKind.SINGLE, ItemKind.EP, ItemKind.ARTIST, ItemKind.PLAYLIST
)

/** The item's kind: the parser-stored [SongItem.kind] when set, else classified from captured signals. */
val SongItem.classifiedKind: ItemKind
    get() = if (kind != ItemKind.UNKNOWN) kind else classifyFromSignals(this)

/** True when the row carries an explicit badge (Settings hide-explicit arrives in A4). */
val SongItem.isExplicit: Boolean get() = badges.any { it.contains("EXPLICIT", ignoreCase = true) }

/** Playable gate: a classified Song with a videoId. (Videos/podcasts are playable ids too, but not songs.) */
val SongItem.isPlayableSong: Boolean get() = classifiedKind == ItemKind.SONG && id.isNotBlank()

/** Recommendable gate for [surface]. Unknown kinds are hidden everywhere by default. */
fun SongItem.isRecommendableOn(surface: Surface): Boolean = when (surface) {
    Surface.HOME, Surface.QUICK_PICKS, Surface.SEARCH_ALL, Surface.RADIO -> classifiedKind == ItemKind.SONG
    Surface.SEARCH_TAB -> classifiedKind in SEARCH_TAB_KINDS
}

/** Keep only items recommendable on [surface], preserving order. */
fun List<SongItem>.recommendableOn(surface: Surface): List<SongItem> = filter { it.isRecommendableOn(surface) }

/**
 * Classify from raw signals, most specific first:
 * live badges/page types, then `musicVideoType`, then destination page type/browseId prefix,
 * then the subtitle type label, then weak fallbacks (plays/views segments, linked artists).
 * The parser stores signals for real responses; manually built items (Room/DataStore) rely on the label fallback.
 */
fun classifyFromSignals(item: SongItem): ItemKind {
    val mv = item.musicVideoType.orEmpty()
    val page = item.destinationPageType.orEmpty()
    val dest = item.browseId.orEmpty()
    val label = item.typeLabel

    // Live: badge, page type, or explicit label — beats every other signal.
    if (item.badges.any { it.contains("LIVE", ignoreCase = true) } ||
        page.contains("LIVE") || label == "Live"
    ) return ItemKind.LIVE

    // Album-track signature (A2): album pages list tracks with OMV/UGC watch types but a
    // fixed-column duration and no byline — those are songs, unlike video rows (views byline).
    if (item.hasFixedColumnDuration && label.isBlank() &&
        !item.subtitle.contains("views", ignoreCase = true) &&
        (mv.contains("_OMV") || mv.contains("UGC"))
    ) return ItemKind.SONG

    // Watch-endpoint music video type (present on every playable search/browse row in captures).
    when {
        mv.contains("PODCAST_EPISODE") -> return ItemKind.EPISODE
        mv.contains("PODCAST") -> return if (label == "Episode") ItemKind.EPISODE else ItemKind.PODCAST
        mv.endsWith("_OMV") || mv.contains("_OMV") -> return ItemKind.MUSIC_VIDEO
        mv.contains("UGC") -> return if (label == "Song") ItemKind.SONG else ItemKind.VIDEO
        mv.contains("OFFICIAL_SOURCE_MUSIC") ->
            return if (label == "Video") ItemKind.VIDEO else ItemKind.MUSIC_VIDEO
        mv.contains("ATV") -> return ItemKind.SONG // official audio track (browse/search "Song" rows)
        mv.isNotBlank() && label == "Song" -> return ItemKind.SONG
    }

    // Catalogue destination: page type first, then browseId prefix conventions.
    when {
        page.contains("PODCAST_EPISODE") || page.contains("EPISODE") -> return ItemKind.EPISODE
        page.contains("PODCAST") -> return ItemKind.PODCAST
        page.contains("ALBUM") -> return albumFamily(label)
        page.contains("ARTIST") || page.contains("USER_CHANNEL") || page.contains("CHANNEL") -> return ItemKind.ARTIST
        page.contains("PLAYLIST") -> return ItemKind.PLAYLIST
        dest.startsWith("MPED") -> return ItemKind.EPISODE
        dest.startsWith("MPSP") -> return ItemKind.PODCAST
        dest.startsWith("MPRE") -> return albumFamily(label)
        dest.startsWith("UC") -> return ItemKind.ARTIST
        dest.startsWith("PL") || dest.startsWith("VL") || dest.startsWith("RD") || dest.startsWith("UU") ->
            return ItemKind.PLAYLIST
    }

    // Subtitle type label (manual items and rows without richer signals).
    when (label) {
        "Song" -> return ItemKind.SONG
        "Album" -> return ItemKind.ALBUM
        "Single" -> return ItemKind.SINGLE
        "EP" -> return ItemKind.EP
        "Artist", "Profile" -> return ItemKind.ARTIST
        "Playlist" -> return ItemKind.PLAYLIST
        "Podcast" -> return ItemKind.PODCAST
        "Episode" -> return ItemKind.EPISODE
        "Video" -> return ItemKind.VIDEO
    }

    // Weak fallbacks for rows with no mvType/label: "views" rows are videos, "plays" rows are songs,
    // and a playable row linking an artist (queue/next items) is treated as a song.
    val subtitle = item.subtitle
    if (subtitle.contains("views", ignoreCase = true)) return ItemKind.VIDEO
    if (item.isPlayable && subtitle.contains("plays", ignoreCase = true)) return ItemKind.SONG
    if (item.isPlayable && item.artistRefs.isNotEmpty()) return ItemKind.SONG
    return ItemKind.UNKNOWN
}

private fun albumFamily(label: String): ItemKind = when (label) {
    "Single" -> ItemKind.SINGLE
    "EP" -> ItemKind.EP
    else -> ItemKind.ALBUM
}

/** Search filter chips. ALL follows the A1 surface allowlist: Songs only (catalogue rows live in their tabs). */
enum class SearchFilter { ALL, SONGS, ALBUMS, ARTISTS, PLAYLISTS }

/** Filter catalogue items by [filter] using the classified kind. Pure; unit-tested. */
fun filterCatalogItems(items: List<SongItem>, filter: SearchFilter): List<SongItem> = when (filter) {
    SearchFilter.ALL -> items.filter { it.classifiedKind == ItemKind.SONG }
    SearchFilter.SONGS -> items.filter { it.classifiedKind == ItemKind.SONG }
    SearchFilter.ALBUMS -> items.filter {
        it.classifiedKind in setOf(ItemKind.ALBUM, ItemKind.SINGLE, ItemKind.EP)
    }
    SearchFilter.ARTISTS -> items.filter { it.classifiedKind == ItemKind.ARTIST }
    SearchFilter.PLAYLISTS -> items.filter { it.classifiedKind == ItemKind.PLAYLIST }
}
