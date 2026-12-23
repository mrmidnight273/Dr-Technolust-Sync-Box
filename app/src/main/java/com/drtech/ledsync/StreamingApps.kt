package com.drtech.ledsync

/** What an app is mostly used for; only drives the suggested look. */
enum class AppKind { VIDEO, GAMES, MUSIC }

/**
 * A well-known TV app. [packages] are known Android TV package names. They differ by region and
 * change over time, so an installed app is also recognized by its exact display name.
 */
data class KnownApp(
    val id: String,
    val name: String,
    val packages: Set<String> = emptySet(),
    val aliases: Set<String> = emptySet(),
    val kind: AppKind = AppKind.VIDEO,
)

object StreamingApps {
    private fun video(id: String, name: String, vararg packages: String, aliases: Set<String> = emptySet()) =
        KnownApp(id, name, packages.toSet(), aliases)
    private fun games(id: String, name: String, vararg packages: String) = KnownApp(id, name, packages.toSet(), kind = AppKind.GAMES)
    private fun music(id: String, name: String, vararg packages: String) = KnownApp(id, name, packages.toSet(), kind = AppKind.MUSIC)

    val all: List<KnownApp> = listOf(
        // Subscription services
        video("netflix", "Netflix", "com.netflix.ninja", "com.netflix.mediaclient"),
        video("prime", "Prime Video", "com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient", aliases = setOf("Amazon Prime Video")),
        video("disney", "Disney+", "com.disney.disneyplus", aliases = setOf("Disney Plus")),
        video("hulu", "Hulu", "com.hulu.livingroomplus", "com.hulu.plus"),
        video("hbomax", "HBO Max", "com.wbd.stream", "com.hbo.hbonow", aliases = setOf("Max")),
        video("appletv", "Apple TV", "com.apple.atve.androidtv.appletv", aliases = setOf("Apple TV+")),
        video("paramount", "Paramount+", "com.cbs.ott", "com.cbs.ca", aliases = setOf("Paramount Plus")),
        video("peacock", "Peacock", "com.peacocktv.peacockandroid", aliases = setOf("Peacock TV")),
        video("starz", "STARZ", "com.bydeluxe.d3.android.program.starz"),
        video("mgmplus", "MGM+", "com.epix.epix.now", aliases = setOf("MGM Plus")),
        video("amcplus", "AMC+", aliases = setOf("AMC Plus")),
        video("discovery", "discovery+", aliases = setOf("Discovery Plus")),
        video("crunchyroll", "Crunchyroll", "com.crunchyroll.crunchyroid"),
        video("hidive", "HIDIVE"),
        video("britbox", "BritBox"),
        video("acorn", "Acorn TV"),
        video("shudder", "Shudder"),
        video("criterion", "The Criterion Channel", aliases = setOf("Criterion Channel")),
        video("mubi", "MUBI", "com.mubi"),
        video("curiosity", "Curiosity Stream", aliases = setOf("CuriosityStream")),
        video("nebula", "Nebula"),
        video("hallmark", "Hallmark+", aliases = setOf("Hallmark Plus")),
        video("bet", "BET+", aliases = setOf("BET Plus")),
        video("viki", "Viki", aliases = setOf("Rakuten Viki")),
        // Live TV and sports
        video("youtubetv", "YouTube TV", "com.google.android.youtube.tvunplugged"),
        video("sling", "Sling TV", "com.sling", aliases = setOf("Sling")),
        video("fubo", "Fubo", "com.fubo.firetv.screen", "tv.fubo.mobile", aliases = setOf("fuboTV")),
        video("philo", "Philo", aliases = setOf("Philo TV")),
        video("directv", "DIRECTV", "com.att.tv", aliases = setOf("DIRECTV STREAM")),
        video("spectrum", "Spectrum TV"),
        video("xfinity", "Xfinity Stream"),
        video("espn", "ESPN", "com.espn.score_center"),
        video("foxone", "FOX One"),
        video("foxsports", "FOX Sports", aliases = setOf("FOX Sports: Watch Live")),
        video("nbc", "NBC", aliases = setOf("The NBC App")),
        video("abc", "ABC"),
        video("dazn", "DAZN", "com.dazn"),
        video("nfl", "NFL"),
        video("nba", "NBA"),
        video("mlb", "MLB"),
        // Free services
        video("youtube", "YouTube", "com.google.android.youtube.tv"),
        video("youtubekids", "YouTube Kids", "com.google.android.youtube.tvkids"),
        video("tubi", "Tubi", "com.tubitv", aliases = setOf("Tubi TV")),
        video("pluto", "Pluto TV", "tv.pluto.android"),
        video("roku", "The Roku Channel", "com.roku.web.trc", aliases = setOf("Roku Channel")),
        video("plex", "Plex", "com.plexapp.android"),
        video("fandango", "Fandango at Home", aliases = setOf("Vudu")),
        video("pbs", "PBS", "com.pbs.video", aliases = setOf("PBS App")),
        video("pbskids", "PBS KIDS Video", aliases = setOf("PBS KIDS")),
        video("kanopy", "Kanopy"),
        video("hoopla", "hoopla"),
        video("crackle", "Crackle"),
        video("xumo", "Xumo Play"),
        video("twitch", "Twitch", "tv.twitch.android.app"),
        video("bbc", "BBC iPlayer"),
        video("itvx", "ITVX"),
        // Players for your own library
        video("kodi", "Kodi", "org.xbmc.kodi"),
        video("jellyfin", "Jellyfin", "org.jellyfin.androidtv", aliases = setOf("Jellyfin for Android TV")),
        video("emby", "Emby", "tv.emby.embyatv", aliases = setOf("Emby for Android TV")),
        video("vlc", "VLC", "org.videolan.vlc"),
        video("stremio", "Stremio", "com.stremio.one"),
        // Games
        games("geforcenow", "GeForce NOW", "com.nvidia.geforcenow"),
        games("steamlink", "Steam Link", "com.valvesoftware.steamlink"),
        games("moonlight", "Moonlight", "com.limelight"),
        games("retroarch", "RetroArch", "com.retroarch", "com.retroarch.aarch64"),
        // Music
        music("spotify", "Spotify", "com.spotify.tv.android"),
        music("youtubemusic", "YouTube Music", "com.google.android.youtube.tvmusic"),
        music("pandora", "Pandora"),
        music("tidal", "TIDAL", "com.aspiro.tidal"),
        music("amazonmusic", "Amazon Music"),
    )

    private fun normalize(label: String) = label.trim().lowercase(java.util.Locale.ROOT)
    private val byPackage = all.flatMap { app -> app.packages.map { it to app } }.toMap()
    private val byLabel = all.flatMap { app -> (app.aliases + app.name).map { normalize(it) to app } }.toMap()

    /** Package name first; the exact display name covers regional or renamed packages. */
    fun find(packageName: String, label: String?): KnownApp? = byPackage[packageName] ?: label?.let { byLabel[normalize(it)] }
}
