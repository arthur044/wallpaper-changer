package io.github.arthur044.wallpaperchanger

import android.app.Application
import android.content.Intent
import android.util.Log
import io.github.arthur044.wallpaperchanger.auth.EncryptedTokenStore
import io.github.arthur044.wallpaperchanger.auth.SpotifyAuth
import io.github.arthur044.wallpaperchanger.core.cache.AlbumArtStore
import io.github.arthur044.wallpaperchanger.core.config.SettingsRepository
import io.github.arthur044.wallpaperchanger.core.lyrics.LrclibClient
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsPrefetch
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsSlot
import io.github.arthur044.wallpaperchanger.core.render.CanvasSpec
import io.github.arthur044.wallpaperchanger.share.LyricsShare
import io.github.arthur044.wallpaperchanger.share.CoverShare
import io.github.arthur044.wallpaperchanger.share.ShareFiles
import io.github.arthur044.wallpaperchanger.share.ShareRenderer
import kotlinx.coroutines.flow.first
import io.github.arthur044.wallpaperchanger.core.spotify.ArtDownloader
import io.github.arthur044.wallpaperchanger.core.render.canvasSpec
import io.github.arthur044.wallpaperchanger.core.render.resizes
import io.github.arthur044.wallpaperchanger.core.spotify.SpotifyApi
import io.github.arthur044.wallpaperchanger.core.theme.PinnedThemeCapture
import io.github.arthur044.wallpaperchanger.core.theme.PinnedThemeStore
import io.github.arthur044.wallpaperchanger.theme.PinnedThemeRepository
import io.github.arthur044.wallpaperchanger.widget.LyricsWidgets
import io.github.arthur044.wallpaperchanger.widget.ThemeWidgets
import io.github.arthur044.wallpaperchanger.bubble.LyricsBubbles
import io.github.arthur044.wallpaperchanger.bubble.appInForeground
import io.github.arthur044.wallpaperchanger.core.lyrics.SyncedLyricsCache
import io.github.arthur044.wallpaperchanger.core.sync.FileRenderMemory
import io.github.arthur044.wallpaperchanger.core.sync.FileTrackIndexStore
import io.github.arthur044.wallpaperchanger.core.sync.SyncEngine
import io.github.arthur044.wallpaperchanger.core.update.InstalledBuild
import io.github.arthur044.wallpaperchanger.core.update.UpdateChannel
import io.github.arthur044.wallpaperchanger.core.update.UpdateClient
import io.github.arthur044.wallpaperchanger.core.update.UpdateController
import io.github.arthur044.wallpaperchanger.update.ApkInstaller
import io.github.arthur044.wallpaperchanger.sync.SyncController
import io.github.arthur044.wallpaperchanger.render.canvasSpecs
import io.github.arthur044.wallpaperchanger.render.defaultDisplayWindowContext
import io.github.arthur044.wallpaperchanger.render.screenMetrics
import io.github.arthur044.wallpaperchanger.wallpaper.LiveWallpaper
import io.github.arthur044.wallpaperchanger.wallpaper.LiveWallpaperFrames
import io.github.arthur044.wallpaperchanger.wallpaper.LiveWallpaperStatus
import io.github.arthur044.wallpaperchanger.wallpaper.SystemLiveWallpaperStatus
import io.github.arthur044.wallpaperchanger.wallpaper.WallpaperUpdater
import io.github.arthur044.wallpaperchanger.render.AlbumBaseCache
import io.github.arthur044.wallpaperchanger.render.WallpaperComposer
import io.github.arthur044.wallpaperchanger.render.WallpaperRenderer
import io.github.arthur044.wallpaperchanger.wallpaper.SystemWallpaperPort
import io.github.arthur044.wallpaperchanger.wallpaper.WallpaperApplier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import io.github.arthur044.wallpaperchanger.core.sync.PlaybackSlot
import io.github.arthur044.wallpaperchanger.core.sync.PlaybackTimeline
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

class WallpaperApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Manual DI: one instance of each long-lived dependency for the whole process. */
class AppContainer(app: Application) {
    /** Lives as long as the process: work that must outlive a screen or a receiver. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings: SettingsRepository = SettingsRepository.create(
        file = File(app.filesDir, "datastore/settings.json"),
        scope = appScope,
        onCorruption = { Log.e(TAG, "Settings file was unreadable; reset to defaults", it) },
    )

    val spotifyAuth = SpotifyAuth(app, EncryptedTokenStore(app))

    val spotifyApi = SpotifyApi(spotifyAuth)

    val artDownloader = ArtDownloader()

    val renderer = WallpaperRenderer()

    /**
     * The official covers and their colors. One instance for the process: its
     * lock is per instance, so a second one on the same directory could trim
     * or rewrite a file the first is reading.
     */
    val albumArtStore = AlbumArtStore(File(app.cacheDir, "album_art"))

    val composer = WallpaperComposer(
        artDownloader,
        renderer,
        AlbumBaseCache(File(app.cacheDir, "album_bases")),
        albumArtStore,
    )

    /**
     * The look the user pinned from a track (Android only). Its cover is the
     * official one from [albumArtStore], or the CDN; its colors come from the
     * wallpaper's own color pass, sharing the album's stored colors.
     */
    val pinnedTheme = PinnedThemeRepository(
        store = PinnedThemeStore(File(app.filesDir, "pinned_theme")),
        capture = PinnedThemeCapture(
            artStore = albumArtStore,
            art = artDownloader,
            colorsOf = { bytes, stored -> withContext(Dispatchers.Default) { renderer.themeColorsOf(bytes, stored) } },
        ),
        scope = appScope,
    )

    /** The pinned theme home screen widgets; redrawn when the theme or their background option changes. */
    val themeWidgets = ThemeWidgets(app, pinnedTheme.theme, settings.settings)

    val applier = WallpaperApplier(SystemWallpaperPort(app))

    // Screen size is read from a window context: the service has no Activity.
    private val screen = app.defaultDisplayWindowContext()

    /** The latest image, for the live wallpaper (the smooth-transition mode). */
    val liveFrames = LiveWallpaperFrames(File(app.filesDir, "live_wallpaper/frame.bin"))

    val liveWallpaperStatus: LiveWallpaperStatus = SystemLiveWallpaperStatus(app)

    val wallpaperUpdater = WallpaperUpdater(
        composer,
        applier,
        settings.settings,
        LiveWallpaper(liveFrames, liveWallpaperStatus),
        canvas = ::currentCanvas,
    )

    /** The wallpaper's canvas for this screen right now; the share image uses the same. */
    fun currentCanvas(): CanvasSpec = canvasSpec(screen.screenMetrics())

    private val renderMemory = FileRenderMemory.create(
        file = File(app.filesDir, "sync_state/last_track.txt"),
        scope = appScope,
        onError = { Log.w(TAG, "Could not read or save the last drawn track", it) },
    )

    private val trackIndexStore = FileTrackIndexStore.create(
        file = File(app.filesDir, "sync_state/track_index.json"),
        scope = appScope,
        onError = { Log.w(TAG, "Could not read or save the track index", it) },
    )

    val syncEngine = SyncEngine(
        source = { spotifyApi.currentlyPlaying() },
        sink = wallpaperUpdater,
        settings = settings.settings,
        memory = renderMemory,
        albumTracks = { albumId -> spotifyApi.albumTracks(albumId) },
        trackIndexStore = trackIndexStore,
    )

    val syncController = SyncController(app, settings, spotifyAuth, appScope)

    /**
     * Where the track playing on this phone is, from Spotify's session, while
     * one of the two sync owners (SyncService, or SpotifyMediaListener in local
     * mode) follows it; null otherwise. Written by them only, each as itself
     * (publish/clear with `this`): no third MediaSession collector.
     */
    val playbackSlot = PlaybackSlot()

    val playback: StateFlow<PlaybackTimeline?> get() = playbackSlot.timeline

    /**
     * Lyrics for the share screen, in memory only. Only the main screen asks,
     * while it is visible (LyricsPrefetch.follow); the sync never does.
     */
    private val lrclib = LrclibClient(userAgent = "WallpaperChanger/${BuildConfig.VERSION_NAME} (Android)")

    val lyrics = LyricsPrefetch(LyricsSlot(lrclib))

    /**
     * Synced lyrics, one LRCLIB lookup per track, shared by everything that
     * follows the line being sung (the widget; the floating bubble), so they
     * never ask twice for the same track.
     */
    private val syncedLyrics = SyncedLyricsCache(lrclib::syncedLyrics, appScope)

    /**
     * The synced lyrics widget (Android only). It follows the track on the
     * wallpaper and the session's position; its LRCLIB lookups are its own,
     * once per track, never the SyncEngine's.
     */
    val lyricsWidgets = LyricsWidgets(
        context = app,
        onScreen = syncEngine.onScreen,
        playback = playback,
        settings = settings.settings,
        theme = pinnedTheme.theme,
        cache = syncedLyrics,
    )

    /**
     * The floating lyrics bubble (Android only, lyrics_bubble): the line being
     * sung over any app. Same inputs and lyrics cache as the widget; no Spotify
     * Web API call.
     */
    val lyricsBubbles = LyricsBubbles(
        context = app,
        onScreen = syncEngine.onScreen,
        playback = playback,
        settings = settings.settings,
        theme = pinnedTheme.theme,
        appInForeground = app.appInForeground(),
        cache = syncedLyrics,
        // Saved only when the bubble is let go: a rare write.
        savePosition = { position ->
            // Three decimals: a thousandth of the screen is below a pixel, and the file stays readable.
            val y = (position.yFraction * 1000).roundToInt() / 1000.0
            settings.update { it.copy(lyricsBubbleSide = position.side, lyricsBubbleY = y) }
        },
        scope = appScope,
    )

    /** Lyrics share images, from the wallpaper's cached base; one temporary file at most. */
    val lyricsShare = LyricsShare(
        composer = composer,
        renderer = ShareRenderer(renderer),
        files = ShareFiles.forApp(app),
        canvas = ::currentCanvas,
        settings = { settings.settings.first() },
    )

    /** "Share cover" images, drawn apart from the wallpaper's cache; same one temporary file. */
    val coverShare = CoverShare(
        composer = composer,
        files = ShareFiles.forApp(app),
        settings = { settings.settings.first() },
    )

    /**
     * The installer's confirmation screen while an update waits for it. Kept
     * so the update section can reopen it: starting it from the background is
     * blocked, and the user may leave it with Home.
     */
    val pendingInstallConfirmation = MutableStateFlow<Intent?>(null)

    val apkInstaller = ApkInstaller(app)

    /** In-app updates from the builds CI publishes on GitHub Releases. */
    val updates = UpdateController(
        source = UpdateClient(),
        installer = apkInstaller,
        installed = InstalledBuild(
            packageName = app.packageName,
            versionCode = BuildConfig.VERSION_CODE,
            versionName = BuildConfig.VERSION_NAME,
            branch = BuildConfig.GIT_BRANCH,
            channel = if (BuildConfig.DEBUG) UpdateChannel.DEBUG else UpdateChannel.RELEASE,
        ),
        downloadDir = File(app.cacheDir, "updates"),
        scope = appScope,
    )

    init {
        // A foldable opened or closed, or the display size (zoom) changed: redraw
        // the track on screen for the new canvas. No Web API call; if the sync is
        // stopped, it redraws on start.
        appScope.launch { screen.canvasSpecs().resizes().collect { syncEngine.redraw() } }
        appScope.launch {
            try {
                themeWidgets.follow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "The theme widget stopped following the pinned theme", e)
            }
        }
        appScope.launch {
            try {
                lyricsWidgets.follow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "The lyrics widget stopped following the song", e)
            }
        }
        appScope.launch {
            try {
                lyricsBubbles.follow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "The lyrics bubble stopped following the song", e)
            }
        }
    }

    private companion object {
        const val TAG = "WallpaperApp"
    }
}
