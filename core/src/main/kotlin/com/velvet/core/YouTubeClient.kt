package com.velvet.core

/**
 * One Innertube "persona" (a YouTube client flavour): clientName + version + its OWN api key +
 * numeric header id + user-agent must stay together. Mixing them causes FAILED_PRECONDITION (M0).
 *
 * ALL persona constants live in this file — the single place to update when they go stale.
 * Capture date: 2026-12-15 (M0, live music.youtube.com ytcfg + sw.js_data; see docs/API_INNERTUBE.md).
 * WEB_REMIX version below is the live-captured one. ANDROID / ANDROID_VR versions are the exact
 * combinations M0 verified returning playabilityStatus OK with plain (non-ciphered) audio urls.
 */
data class YouTubeClient(
    val clientName: String,
    val clientVersion: String,
    /** Numeric id sent in X-YouTube-Client-Name header. */
    val clientId: String,
    val apiKey: String,
    val userAgent: String,
    val osVersion: String? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val androidSdkVersion: Int? = null,
    val osName: String? = null,
    val platform: String? = null,
) {
    companion object {
        /** Music web. Search/suggestions/next OK live; player needs PO-token (UNPLAYABLE) — see ADR-001. */
        val WEB_REMIX = YouTubeClient(
            clientName = "WEB_REMIX",
            clientVersion = "1.20261213.16.00", // captured 2026-12-15 from live ytcfg
            clientId = "67",
            apiKey = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30",
            userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        )

        /** Guest player (M0-verified OK, plain urls). First choice in the guest cascade. */
        val ANDROID = YouTubeClient(
            clientName = "ANDROID",
            clientVersion = "20.10.38", // M0-verified 2026-12-15; do NOT use 21.03.36 (OK but no urls)
            clientId = "3",
            apiKey = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w",
            userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip",
            osVersion = "11",
            deviceMake = "Google",
            deviceModel = "Pixel 8",
            androidSdkVersion = 30,
        )

        /**
         * visionOS 0.1. Preferred guest player since 2026-12-21 (verified live): with the
         * visitorData token in the context its URLs are ordinary, complete range-served
         * streams (206 for every byte range, including seeks past 1 MB). Without visitorData
         * it answers "Sign in to confirm you're not a bot". The newer 1.02 build and the
         * ANDROID/IOS personas fail today: 1.02 asks for sign-in, and ANDROID/IOS URLs return
         * HTTP 403 for every range past the first ~1 MB (OTF segments), which is what made
         * playback stop at the end of the buffered grey line.
         */
        val VISIONOS_0_1 = YouTubeClient(
            clientName = "VISIONOS",
            clientVersion = "0.1", // verified live 2026-12-21
            clientId = "101",
            apiKey = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30", // music.youtube.com key (our API host)
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_6) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15",
            osVersion = "1.3",
            deviceMake = "Apple",
            deviceModel = "RealityDevice14,1",
            osName = "VISION_OS",
            platform = "MOBILE",
        )

        /** Longer-lived visionOS profile kept as the first fallback when 0.1 is rejected. */
        val VISIONOS = YouTubeClient(
            clientName = "VISIONOS",
            clientVersion = "1.02", // yt-dlp constants, verified live 2026-12-16
            clientId = "101",
            apiKey = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30", // music.youtube.com key (our API host)
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            osVersion = "26.5.23O471",
            deviceMake = "Apple",
            deviceModel = "RealityDevice17,1",
            osName = "visionOS",
        )

        /** Guest player fallback (M0-verified OK, plain urls). */
        val ANDROID_VR = YouTubeClient(
            clientName = "ANDROID_VR",
            clientVersion = "1.65.10", // M0-verified 2026-12-15
            clientId = "28",
            apiKey = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            androidSdkVersion = 32,
        )

        /** Authed-only in M0 test (guest = LOGIN_REQUIRED). Used first only when cookie != null. */
        val ANDROID_MUSIC = YouTubeClient(
            clientName = "ANDROID_MUSIC",
            clientVersion = "6.37.50", // M0-tested 2026-12-15 (LOGIN_REQUIRED as guest)
            clientId = "21",
            apiKey = "AIzaSyAOghZGza2MQSZkY_zfZ370N-PUdXEo8AI",
            userAgent = "com.google.android.apps.youtube.music/6.37.50 (Linux; U; Android 14) gzip",
            osVersion = "14",
            deviceMake = "Google",
            deviceModel = "Pixel 8",
            androidSdkVersion = 34,
        )

        /**
         * Lyrics-only persona: YouTube serves `timedLyricsData` only to recent
         * Android Music clients. Verified live 2026-12-16 against the older
         * [ANDROID_MUSIC] version, which gets the plain description shelf
         * instead. Kept apart from [ANDROID_MUSIC] because playback was
         * verified on that exact version and must not drift with a lyrics fix.
         */
        val ANDROID_MUSIC_LYRICS = ANDROID_MUSIC.copy(
            clientVersion = "7.21.50",
            userAgent = "com.google.android.apps.youtube.music/7.21.50 (Linux; U; Android 14) gzip",
        )

        /** Captured for completeness; M0 test with this combo returned FAILED_PRECONDITION. */
        val IOS = YouTubeClient(
            clientName = "IOS",
            clientVersion = "19.29.1",
            clientId = "5",
            apiKey = "AIzaSyB-63vPrdThhKuerbB2N_l7Kwwcxj6yUAc",
            userAgent = "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)",
            osVersion = "17.5.1.21F90",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
        )
    }
}
