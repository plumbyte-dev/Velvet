package com.velvet.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

// --- small JsonObject helpers (responses are big; we extract only fields Velvet uses) ---

private fun JsonObject?.str(key: String): String? =
    (this?.get(key) as? JsonPrimitive)?.contentOrNull

private fun JsonObject?.lng(key: String): Long? =
    this?.get(key)?.let { (it as? JsonPrimitive)?.let { p -> p.longOrNull ?: p.contentOrNull?.toLongOrNull() } }

private fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject

/** Depth-first collect every object that has [key] (its value is appended via [visit]). */
private fun collect(root: JsonElement, key: String, out: MutableList<JsonObject>) {
    when (root) {
        is JsonArray -> root.forEach { collect(it, key, out) }
        is JsonObject -> {
            root[key]?.let { if (it is JsonObject) out += it }
            root.values.forEach { collect(it, key, out) }
        }
        else -> Unit
    }
}

private fun hasKeyDeep(root: JsonElement, key: String): Boolean = when (root) {
    is JsonArray -> root.any { hasKeyDeep(it, key) }
    is JsonObject -> root.containsKey(key) || root.values.any { hasKeyDeep(it, key) }
    else -> false
}

/** Concatenate all `runs[].text` under this element (titles/bylines are run-based). */
private fun runsText(el: JsonElement?): String {
    val runs = (el as? JsonObject)?.get("runs") as? JsonArray ?: return ""
    return runs.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull }.joinToString("")
}

/** One text run with its navigation endpoint resolved (A1 taxonomy signals). */
private data class RunInfo(
    val text: String,
    val browseId: String? = null,
    val pageType: String? = null,
    val videoId: String? = null,
    val browseParams: String? = null,
)

/** Runs of flex column [i], keeping each run's browse/watch endpoint. */
private fun colRuns(item: JsonObject, i: Int): List<RunInfo> {
    val cols = item.get("flexColumns") as? JsonArray
    val col = ((cols?.getOrNull(i) as? JsonObject)?.get("musicResponsiveListItemFlexColumnRenderer") as? JsonObject)
    return runsOf(col?.get("text"))
}

/** Runs under a `{runs:[...]}` element (titles/subtitles of cards, two-row items), with endpoints. */
private fun runsOf(el: JsonElement?): List<RunInfo> {
    val runs = (el as? JsonObject)?.get("runs") as? JsonArray ?: return emptyList()
    return runs.mapNotNull { runEl ->
        val run = runEl as? JsonObject ?: return@mapNotNull null
        val text = ((run["text"] as? JsonPrimitive)?.contentOrNull).orEmpty()
        val nav = run.obj("navigationEndpoint")
        val browse = nav?.obj("browseEndpoint")
        RunInfo(
            text = text,
            browseId = browse?.str("browseId"),
            pageType = browse?.let { firstStringValue(it, "pageType") },
            videoId = nav?.obj("watchEndpoint")?.str("videoId"),
            browseParams = browse?.str("params"),
        )
    }
}

/** Artist refs from subtitle runs pointing at a channel/artist (shared by row/card parsers). */
private fun artistRefsFrom(runs: List<RunInfo>): List<ArtistRef> = runs.filter { run ->
    val id = run.browseId ?: return@filter false
    val isArtistDest = run.pageType?.let { it.contains("ARTIST") || it.contains("CHANNEL") } == true
    val notOtherColumn = !id.startsWith("MPRE") && !id.startsWith("MPSP") && !id.startsWith("MPED")
    (isArtistDest || (notOtherColumn && id.startsWith("UC"))) && run.text.isNotBlank()
}.map { ArtistRef(it.text.trim(), it.browseId) }

/** Badge icon types collected anywhere under [root] (explicit/live markers). */
private fun badgesOf(root: JsonObject): List<String> {
    val badgeObjs = mutableListOf<JsonObject>()
    collect(root, "musicInlineBadgeRenderer", badgeObjs)
    return badgeObjs.mapNotNull { badge ->
        badge.obj("icon")?.str("iconType")
            ?: badge.obj("accessibilityData")?.obj("accessibilityData")?.str("label")
    }
}

/** First string value stored under [key] anywhere below [root] (document order). */
private fun firstStringValue(root: JsonElement, key: String): String? {
    when (root) {
        is JsonArray -> for (el in root) firstStringValue(el, key)?.let { return it }
        is JsonObject -> {
            root[key]?.let { el -> (el as? JsonPrimitive)?.contentOrNull?.let { return it } }
            for (el in root.values) firstStringValue(el, key)?.let { return it }
        }
        else -> Unit
    }
    return null
}

/** All string values stored under [key] anywhere below [root] (document order, may repeat). */
private fun allStringValues(root: JsonElement, key: String, out: MutableList<String> = mutableListOf()): List<String> {
    when (root) {
        is JsonArray -> root.forEach { allStringValues(it, key, out) }
        is JsonObject -> {
            root[key]?.let { el -> (el as? JsonPrimitive)?.contentOrNull?.let { out += it } }
            root.values.forEach { allStringValues(it, key, out) }
        }
        else -> Unit
    }
    return out
}

/** "3:34" / "1:02:03" -> milliseconds; null when unparseable. */
private fun parseDurationMs(text: String?): Long? {
    val parts = text?.trim()?.split(':') ?: return null
    if (parts.size !in 2..3 || parts.any { it.toLongOrNull() == null }) return null
    return parts.fold(0L) { acc, p -> acc * 60 + (p.toLong() * 1000) }
}

/** Shelf header title when [el] carries a carousel/shelf header renderer below it, else null. */
private fun shelfTitleOf(el: JsonObject): String? {
    el.obj("musicCarouselShelfRenderer")?.obj("header")
        ?.obj("musicCarouselShelfBasicHeaderRenderer")?.let { runsText(it["title"]).ifBlank { null }?.let { t -> return t } }
    el.obj("musicShelfRenderer")?.let { runsText(it["title"]).ifBlank { null }?.let { t -> return t } }
    el.obj("musicCardShelfRenderer")?.obj("header")
        ?.obj("musicCardShelfHeaderRenderer")?.let { runsText(it["title"]).ifBlank { null }?.let { t -> return t } }
    return null
}

private fun firstVideoId(el: JsonElement?): String? {
    if (el == null) return null
    val found = mutableListOf<JsonObject>()
    collect(el, "watchEndpoint", found)
    return found.firstOrNull()?.str("videoId")
}

private fun firstThumbnailUrl(el: JsonElement?): String? {
    if (el == null) return null
    return when (el) {
        is JsonArray -> el.firstNotNullOfOrNull { firstThumbnailUrl(it) }
        is JsonObject -> {
            val thumbs = el["thumbnails"] as? JsonArray
            val url = ((thumbs?.firstOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull
            url ?: el.values.firstNotNullOfOrNull { firstThumbnailUrl(it) }
        }
        else -> null
    }
}

private val durationRegex = Regex("""\d+:\d{2}(:\d{2})?""")

private fun firstBrowseId(el: JsonElement?): String? {
    val found = mutableListOf<JsonObject>()
    if (el != null) collect(el, "browseEndpoint", found)
    return found.firstOrNull()?.str("browseId")
}

/** Items parsed under one shelf/section header (browse carousels); [title] is null outside shelves. */
data class ItemSection(val title: String?, val items: List<SongItem>)

/**
 * A browse page: optional immersive header (artist/album hero), its shelf sections, and the
 * header bio ([description], empty when the page has none - artist pages carry one).
 */
data class BrowsePage(
    val header: SongItem?,
    val sections: List<ItemSection>,
    val description: String = "",
)

/**
 * Shared parser for search and browse responses (v2, A1): every musicResponsiveListItemRenderer row,
 * in order, with taxonomy signals captured — run endpoints (artist/album browseIds), `musicVideoType`,
 * badges, duration, and the shelf title the row sits under. Playable rows carry a videoId;
 * album/artist/playlist rows carry their destination browseId instead.
 */
fun parseResponsiveItems(root: JsonObject, sectionTitle: String? = null): List<SongItem> {
    val items = mutableListOf<JsonObject>()
    collect(root, "musicResponsiveListItemRenderer", items)
    val seen = mutableSetOf<String>()
    return items.mapNotNull { item ->
        parseResponsiveItem(item, sectionTitle)?.takeIf { parsed ->
            val key = parsed.id.ifBlank { parsed.browseId.orEmpty() }.ifBlank { parsed.title }
            key.isNotBlank() && seen.add(key)
        }
    }
}

/** Parse one responsive row into a fully classified [SongItem] (signals folded into [SongItem.kind]). */
private fun parseResponsiveItem(item: JsonObject, sectionTitle: String?): SongItem? {
    fun colText(i: Int): String = colRuns(item, i).joinToString("") { it.text }
    val videoId = colRuns(item, 0).firstOrNull { it.videoId != null }?.videoId ?: firstVideoId(item)
    // Destination: the row's own navigation endpoint first, then the title run's, then any browse id.
    // Only exposed as browseId when there is no videoId (song rows link artists/albums in their runs).
    val navBrowse = item.obj("navigationEndpoint")?.obj("browseEndpoint")
    val destBrowseId = navBrowse?.str("browseId")
        ?: colRuns(item, 0).firstOrNull { it.browseId != null }?.browseId
        ?: if (videoId == null) firstBrowseId(item) else null
    val destPageType = navBrowse?.let { firstStringValue(it, "pageType") }
        ?: colRuns(item, 0).firstOrNull { it.pageType != null }?.pageType
    val subtitle = colText(1)
    val fixedText = (item.get("fixedColumns") as? JsonArray).orEmpty()
        .joinToString(" ") { runsText(((it as? JsonObject)?.obj("musicResponsiveListItemFixedColumnRenderer"))?.get("text")) }
    val fixedDuration = durationRegex.findAll(fixedText).lastOrNull()?.value
    val durationText = durationRegex.findAll(subtitle).lastOrNull()?.value
        ?: fixedDuration
        ?: durationRegex.findAll(colText(2)).lastOrNull()?.value
    // Linked artists: subtitle runs pointing at a channel/artist (not the album/podcast columns).
    val artistRefs = artistRefsFrom(colRuns(item, 1))
    // Linked album: third column pointing at an album destination (browse song rows).
    val albumRef = colRuns(item, 2).firstOrNull { run ->
        val id = run.browseId ?: return@firstOrNull false
        id.startsWith("MPRE") || run.pageType?.contains("ALBUM") == true
    }?.let { AlbumRef(it.text.trim(), it.browseId) }
    val badges = badgesOf(item)
    val raw = SongItem(
        id = videoId.orEmpty(),
        title = colText(0),
        subtitle = subtitle,
        durationText = durationText,
        thumbnailUrl = firstThumbnailUrl(item),
        browseId = if (videoId == null) destBrowseId else null,
        musicVideoType = allStringValues(item, "musicVideoType").firstOrNull(),
        badges = badges,
        artistRefs = artistRefs,
        albumRef = albumRef,
        durationMs = parseDurationMs(durationText),
        sectionTitle = sectionTitle,
        destinationPageType = destPageType,
        browseParams = navBrowse?.str("params")
            ?: colRuns(item, 0).firstOrNull { it.browseId == destBrowseId }?.browseParams,
        hasFixedColumnDuration = fixedDuration != null,
    )
    return raw.copy(kind = raw.classifiedKind)
}

/**
 * Parse one `musicTwoRowItemRenderer` card (browse carousels: albums, singles, videos, related
 * artists). The card's own navigationEndpoint carries the destination browse/watch target;
 * the title run usually repeats it. Subtitle text is the byline ("Single • 2026", "2023", views…).
 */
private fun parseTwoRowItem(item: JsonObject, sectionTitle: String?): SongItem? {
    val titleRuns = runsOf(item.get("title"))
    val subtitleRuns = runsOf(item.get("subtitle"))
    val nav = item.obj("navigationEndpoint")
    val navBrowse = nav?.obj("browseEndpoint")
    val videoId = nav?.obj("watchEndpoint")?.str("videoId")
        ?: titleRuns.firstOrNull { it.videoId != null }?.videoId
        ?: firstVideoId(item)
    val destBrowseId = navBrowse?.str("browseId")
        ?: titleRuns.firstOrNull { it.browseId != null }?.browseId
    val destPageType = navBrowse?.let { firstStringValue(it, "pageType") }
        ?: titleRuns.firstOrNull { it.pageType != null }?.pageType
    val subtitle = subtitleRuns.joinToString("") { it.text }
    val durationText = durationRegex.findAll(subtitle).lastOrNull()?.value
    val title = titleRuns.joinToString("") { it.text }.trim()
    if (title.isBlank()) return null
    val raw = SongItem(
        id = videoId.orEmpty(),
        title = title,
        subtitle = subtitle,
        durationText = durationText,
        thumbnailUrl = firstThumbnailUrl(item),
        browseId = if (videoId == null) destBrowseId else null,
        musicVideoType = allStringValues(item, "musicVideoType").firstOrNull(),
        badges = badgesOf(item),
        artistRefs = artistRefsFrom(subtitleRuns),
        durationMs = parseDurationMs(durationText),
        sectionTitle = sectionTitle,
        destinationPageType = destPageType,
        browseParams = navBrowse?.str("params")
            ?: titleRuns.firstOrNull { it.browseId == destBrowseId }?.browseParams,
    )
    return raw.copy(kind = raw.classifiedKind)
}

/**
 * Parse a `musicCardShelfRenderer` top card (search's main-result artist/album card). Without this
 * the exact artist a user searched for never appeared as a row (A1.1 fix). Only catalogue cards
 * (browse destination) are emitted: song top-cards carry a watch destination and no browseId —
 * emitting them would add a phantom unplayable duplicate of their `contents` song, which the
 * section walk parses separately right after the card anyway.
 */
private fun parseCardItem(card: JsonObject, sectionTitle: String?): SongItem? {
    val titleRuns = runsOf(card.get("title"))
    val subtitleRuns = runsOf(card.get("subtitle"))
    val destBrowseId = titleRuns.firstOrNull { it.browseId != null }?.browseId ?: return null
    val destPageType = titleRuns.firstOrNull { it.pageType != null }?.pageType
    val title = titleRuns.joinToString("") { it.text }.trim()
    if (title.isBlank()) return null
    val raw = SongItem(
        id = "",
        title = title,
        subtitle = subtitleRuns.joinToString("") { it.text },
        thumbnailUrl = card.obj("thumbnail")?.let { firstThumbnailUrl(it) } ?: firstThumbnailUrl(card),
        browseId = destBrowseId,
        badges = badgesOf(card),
        artistRefs = artistRefsFrom(subtitleRuns),
        sectionTitle = sectionTitle,
        destinationPageType = destPageType,
        browseParams = titleRuns.firstOrNull { it.browseId == destBrowseId }?.browseParams,
    )
    return raw.copy(kind = raw.classifiedKind)
}

/**
 * Parse a response into shelf sections, preserving order: items under a carousel/shelf header
 * carry that header as their section title ([ItemSection.title] repeats it for grouping).
 * Items outside any shelf form a trailing section with a null title. Duplicates are dropped.
 */
fun parseSections(root: JsonObject): List<ItemSection> {
    val flat = mutableListOf<SongItem>()
    val seen = mutableSetOf<String>()
    fun walk(el: JsonElement, section: String?) {
        when (el) {
            is JsonArray -> el.forEach { walk(it, section) }
            is JsonObject -> {
                val effective = shelfTitleOf(el) ?: section
                fun add(parsed: SongItem?) {
                    parsed ?: return
                    val key = parsed.id.ifBlank { parsed.browseId.orEmpty() }.ifBlank { parsed.title }
                    if (key.isNotBlank() && seen.add(key)) flat += parsed
                }
                (el["musicResponsiveListItemRenderer"] as? JsonObject)?.let { add(parseResponsiveItem(it, effective)) }
                (el["musicTwoRowItemRenderer"] as? JsonObject)?.let { add(parseTwoRowItem(it, effective)) }
                (el["musicCardShelfRenderer"] as? JsonObject)?.let { add(parseCardItem(it, effective)) }
                el.values.forEach { walk(it, effective) }
            }
            else -> Unit
        }
    }
    walk(root, null)
    return flat.groupBy { it.sectionTitle }.entries.map { (title, items) -> ItemSection(title, items) }
}

/** Largest thumbnail url under [root] (widest thumbnails entry) — immersive hero banners. */
private fun largestThumbnailUrl(root: JsonElement?): String? {
    root ?: return null
    var bestUrl: String? = null
    var bestWidth = -1
    fun walk(el: JsonElement) {
        when (el) {
            is JsonArray -> el.forEach { walk(it) }
            is JsonObject -> {
                val url = el.str("url")
                val w = ((el["width"] as? JsonPrimitive)?.intOrNull) ?: -1
                if (url != null && w > bestWidth) {
                    bestWidth = w
                    bestUrl = url
                }
                el.values.forEach { walk(it) }
            }
            else -> Unit
        }
    }
    walk(root)
    return bestUrl
}

/** One mood/genre category tile destination (A2 Categories): title + browse target + tile color. */
data class CategoryItem(
    val title: String,
    val browseId: String,
    val params: String? = null,
    /** Unsigned ARGB from `solid.leftStripeColor`, as a positive Long (0xAARRGGBB). */
    val colorArgb: Long? = null,
)

/** A titled group of category tiles (e.g. "Moods & moments", "Genres"). */
data class CategoryGroup(val title: String?, val items: List<CategoryItem>)

/**
 * Parse mood/genre category tiles from a browse response (FEmusic_moods_and_genres page grids,
 * or the Explore page's Moods carousel): `musicNavigationButtonRenderer` buttons grouped by the
 * nearest grid/shelf header title, in document order.
 */
fun parseCategories(root: JsonObject): List<CategoryGroup> {
    val flat = mutableListOf<Pair<String?, CategoryItem>>()
    val seen = mutableSetOf<String>()
    fun walk(el: JsonElement, group: String?) {
        when (el) {
            is JsonArray -> el.forEach { walk(it, group) }
            is JsonObject -> {
                val effective = shelfTitleOf(el)
                    ?: el.obj("gridRenderer")?.obj("header")?.obj("gridHeaderRenderer")
                        ?.let { runsText(it["title"]).ifBlank { null } }
                    ?: group
                (el["musicNavigationButtonRenderer"] as? JsonObject)?.let { btn ->
                    val title = runsText(btn.get("buttonText")).trim()
                    val browse = btn.obj("clickCommand")?.obj("browseEndpoint")
                    val browseId = browse?.str("browseId")
                    if (title.isNotBlank() && browseId != null) {
                        val color = btn.obj("solid")?.get("leftStripeColor")
                            ?.let { (it as? JsonPrimitive)?.longOrNull }
                            ?.let { if (it < 0) it + 4294967296L else it }
                        val item = CategoryItem(title, browseId, browse.str("params"), color)
                        val key = "$browseId/${browse.str("params")}/$title"
                        if (seen.add(key)) flat += effective to item
                    }
                }
                el.values.forEach { walk(it, effective) }
            }
            else -> Unit
        }
    }
    walk(root, null)
    return flat.groupBy { it.first }.entries.map { (title, pairs) ->
        CategoryGroup(title, pairs.map { it.second })
    }
}

/**
 * Parse the page header (artist/album/category hero) from a browse response:
 * title, monthly-audience/subtitle line, and the widest banner thumbnail. Null when absent.
 * Covers immersive (artist), responsive (album: subtitle + secondSubtitle + strapline artist),
 * visual, and plain header renderers.
 */
/** First header renderer on a browse page (immersive artist header, else responsive/visual/plain). */
private fun browseHeaderObject(root: JsonObject): JsonObject? {
    for (key in listOf(
        "musicImmersiveHeaderRenderer",
        "musicResponsiveHeaderRenderer",
        "musicVisualHeaderRenderer",
        "musicHeaderRenderer",
    )) {
        val header = mutableListOf<JsonObject>()
        collect(root, key, header)
        header.firstOrNull()?.let { return it }
    }
    return null
}

fun parseBrowseHeader(root: JsonObject): SongItem? {
    val h = browseHeaderObject(root) ?: return null
    val title = runsText(h["title"]).trim()
    if (title.isBlank()) return null
    val monthly = runsText(h["monthlyListenerCount"])
    val parts = listOf(runsText(h["subtitle"]), runsText(h["secondSubtitle"]))
        .map { it.trim() }.filter { it.isNotBlank() }
    val subtitle = monthly.ifBlank { parts.joinToString(" \u2022 ") }
    return SongItem(
        id = "",
        title = title,
        subtitle = subtitle,
        thumbnailUrl = largestThumbnailUrl(h["thumbnail"]) ?: firstThumbnailUrl(h),
        artistRefs = artistRefsFrom(runsOf(h.get("straplineTextOne"))),
    )
}

/** Parse a browse response into header + sections + header description (artist/album pages). */
fun parseBrowsePage(root: JsonObject): BrowsePage = BrowsePage(
    header = parseBrowseHeader(root),
    sections = parseSections(root),
    description = browseHeaderObject(root)?.let { runsText(it["description"]).trim() }.orEmpty(),
)

/** Parse a search response into catalogue items (songs plus album/artist/playlist rows). */
fun parseSearch(root: JsonObject): List<SongItem> = parseSections(root).flatMap { it.items }

/** Parse a browse (home feed) response into sections, preserving shelf titles/order (A1 v2). */
fun parseBrowseSections(root: JsonObject): List<ItemSection> = parseSections(root)

/** Parse a browse (home feed) response into catalogue items; playable songs carry videoIds. */
fun parseBrowse(root: JsonObject): List<SongItem> = parseSections(root).flatMap { it.items }

/** Parse player response. Audio formats keep their plain `url` only (ciphered ones become null). */
fun parsePlayer(root: JsonObject): PlayerResult {
    val playability = root.obj("playabilityStatus")
    val reason = playability.str("reason")
        ?: runsText(playability.obj("errorScreen")?.obj("playerErrorMessageRenderer")?.get("reason"))
    val details = root.obj("videoDetails")
    val streaming = root.obj("streamingData")
    val formats = (streaming?.get("adaptiveFormats") as? JsonArray).orEmpty()
        .mapNotNull { it as? JsonObject }
        .filter { it.str("mimeType")?.startsWith("audio/") == true }
        .map { f ->
            AudioFormat(
                itag = ((f["itag"] as? JsonPrimitive)?.intOrNull) ?: -1,
                mimeType = f.str("mimeType").orEmpty(),
                bitrate = ((f["bitrate"] as? JsonPrimitive)?.intOrNull) ?: 0,
                url = f.str("url"), // null when only signatureCipher is present
                contentLength = f.lng("contentLength"),
                audioSampleRate = f.str("audioSampleRate")?.toIntOrNull(),
                loudnessDb = (f["loudnessDb"] as? JsonPrimitive)?.doubleOrNull,
            )
        }
    // Video-only adaptive tracks (the in-player video view merges one with the audio above).
    val videos = (streaming?.get("adaptiveFormats") as? JsonArray).orEmpty()
        .mapNotNull { it as? JsonObject }
        .filter { it.str("mimeType")?.startsWith("video/") == true }
        .map { f ->
            VideoFormat(
                itag = ((f["itag"] as? JsonPrimitive)?.intOrNull) ?: -1,
                mimeType = f.str("mimeType").orEmpty(),
                bitrate = ((f["bitrate"] as? JsonPrimitive)?.intOrNull) ?: 0,
                url = f.str("url"),
                contentLength = f.lng("contentLength"),
                width = f.str("width")?.toIntOrNull() ?: ((f["width"] as? JsonPrimitive)?.intOrNull),
                height = f.str("height")?.toIntOrNull() ?: ((f["height"] as? JsonPrimitive)?.intOrNull),
            )
        }
    return PlayerResult(
        status = playability.str("status"),
        reason = reason,
        videoId = details.str("videoId"),
        title = details.str("title"),
        author = details.str("author"),
        lengthSeconds = details.lng("lengthSeconds"),
        expiresInSeconds = streaming.lng("expiresInSeconds"),
        audioFormats = formats,
        videoFormats = videos,
    )
}

/** Parse a `next` (watch-next/queue) response: playlistPanelVideoRenderer items + selected index.
 *  Byline runs carry artist/album endpoints (captured as refs); queue rows classify as songs
 *  via the playable+artist fallback unless a stronger signal says otherwise. */
fun parseNext(root: JsonObject): NextResult {
    val panels = mutableListOf<JsonObject>()
    collect(root, "playlistPanelVideoRenderer", panels)
    val items = panels.mapNotNull { p ->
        val id = p.str("videoId") ?: firstVideoId(p) ?: return@mapNotNull null
        val bylineRuns = (p.obj("longBylineText")?.get("runs") as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
        fun runBrowse(run: JsonObject): Pair<String?, String?> {
            val browse = run.obj("navigationEndpoint")?.obj("browseEndpoint") ?: return null to null
            return browse.str("browseId") to firstStringValue(browse, "pageType")
        }
        val artistRefs = bylineRuns.mapNotNull { run ->
            val (id2, page) = runBrowse(run)
            val name = run.str("text")?.trim().orEmpty()
            if (id2 != null && name.isNotBlank() &&
                (id2.startsWith("UC") || page?.contains("ARTIST") == true)
            ) ArtistRef(name, id2) else null
        }
        val albumRef = bylineRuns.firstNotNullOfOrNull { run ->
            val (id2, page) = runBrowse(run)
            val name = run.str("text")?.trim().orEmpty()
            if (id2 != null && name.isNotBlank() &&
                (id2.startsWith("MPRE") || page?.contains("ALBUM") == true)
            ) AlbumRef(name, id2) else null
        }
        val durationText = runsText(p.get("lengthText")).ifBlank { null }
        val raw = SongItem(
            id = id,
            title = runsText(p.get("title")),
            subtitle = runsText(p.get("longBylineText")),
            durationText = durationText,
            thumbnailUrl = firstThumbnailUrl(p),
            artistRefs = artistRefs,
            albumRef = albumRef,
            durationMs = parseDurationMs(durationText),
        )
        raw.copy(kind = raw.classifiedKind)
    }
    val selected = panels.indexOfFirst { (it["selected"] as? JsonPrimitive)?.contentOrNull == "true" }
    return NextResult(
        items = items,
        selectedIndex = selected,
        hasContinuation = hasKeyDeep(root, "continuation") || hasKeyDeep(root, "continuationEndpoint"),
    )
}

/** Parse get_search_suggestions response into plain suggestion strings. */
fun parseSuggestions(root: JsonObject): List<String> {
    val found = mutableListOf<JsonObject>()
    collect(root, "searchSuggestionRenderer", found)
    return found.mapNotNull { runsText(it.get("suggestion")).ifBlank { null } }
}
