package com.pereiranord.ilhadinamica.island

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.graphics.Color
import androidx.palette.graphics.Palette
import com.pereiranord.ilhadinamica.data.CardType
import com.pereiranord.ilhadinamica.data.Settings
import java.util.concurrent.Executors
import androidx.core.graphics.drawable.toBitmap
import com.pereiranord.ilhadinamica.lyrics.Lyrics

/**
 * Follows the phone's media sessions (needs notification access) and keeps a [MediaOngoing] card up to date.
 * Picks the session that is playing; a paused one stays for "player close delay" seconds, then goes away.
 */
object MediaTracker {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var msm: MediaSessionManager? = null
    private var appContext: Context? = null
    private var controllers: List<MediaController> = emptyList()
    private var active: MediaController? = null
    private val callbacks = mutableMapOf<MediaController, MediaController.Callback>()
    private var lastArt: Bitmap? = null
    private var lastColors: Pair<Color?, Color?> = null to null
    private val removePaused = Runnable { IslandController.removeOngoing(CardType.MEDIA.name) }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> onSessions(list ?: emptyList()) }

    fun start(context: Context, listener: ComponentName) {
        appContext = context.applicationContext
        val m = context.getSystemService(MediaSessionManager::class.java)
        msm = m
        runCatching {
            m.addOnActiveSessionsChangedListener(sessionsListener, listener, main)
            onSessions(m.getActiveSessions(listener))
        }
    }

    fun stop() {
        runCatching { msm?.removeOnActiveSessionsChangedListener(sessionsListener) }
        callbacks.forEach { (c, cb) -> c.unregisterCallback(cb) }
        callbacks.clear()
        controllers = emptyList()
        active = null
        IslandController.removeOngoing(CardType.MEDIA.name)
    }

    private fun onSessions(list: List<MediaController>) {
        val gone = callbacks.keys.filter { c -> list.none { it.sessionToken == c.sessionToken } }
        gone.forEach { c -> callbacks.remove(c)?.let { c.unregisterCallback(it) } }
        for (c in list) {
            if (callbacks.keys.any { it.sessionToken == c.sessionToken }) continue
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = choose()
                override fun onMetadataChanged(metadata: MediaMetadata?) = choose()
                override fun onSessionDestroyed() = choose()
            }
            c.registerCallback(cb, main)
            callbacks[c] = cb
        }
        controllers = list
        choose()
    }

    private fun choose() {
        val playing = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val pick = playing ?: active?.takeIf { a -> controllers.any { it.sessionToken == a.sessionToken } } ?: controllers.firstOrNull()
        active = pick
        publish(pick)
    }

    private fun publish(c: MediaController?) {
        val md = c?.metadata
        val st = c?.playbackState
        if (c == null || md == null || st == null || st.state == PlaybackState.STATE_NONE || st.state == PlaybackState.STATE_STOPPED) {
            main.removeCallbacks(removePaused)
            IslandController.removeOngoing(CardType.MEDIA.name)
            return
        }
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val playing = st.state == PlaybackState.STATE_PLAYING || st.state == PlaybackState.STATE_BUFFERING
        val label = labelCache.getOrPut(c.packageName) {
            appContext?.let { ctx ->
                runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(c.packageName, 0)).toString() }.getOrNull()
            } ?: c.packageName
        }

        val album = md.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val durationMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
        // Same song or a new one? A new title alone is not enough: some apps put the current lyric line in
        // the title. A new song changes the player, the length or the album, or starts again from zero.
        val pos = if (st.state == PlaybackState.STATE_PLAYING && st.lastPositionUpdateTime > 0)
            st.position + ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        else st.position
        val sameSong = c.packageName == trackPkg && durationMs == trackDuration && album == trackAlbum &&
            (title == trackTitle || pos >= trackPos - 3000)
        if (!sameSong) {
            trackId++
            trackTitle = title
            trackArtist = artist
        }
        trackPkg = c.packageName; trackDuration = durationMs; trackAlbum = album; trackPos = pos
        val songTitle = trackTitle
        val songArtist = trackArtist
        val id = trackId
        val lyrics = if (!Settings.lyricsOnline.get()) null else appContext?.let { ctx ->
            Lyrics.cached(ctx, songTitle, songArtist) ?: run {
                Lyrics.request(ctx, songTitle, songArtist, album, durationMs) { if (active === c) publish(c) }
                null
            }
        }
        val custom = st.customActions.orEmpty().take(4).map { a ->
            MediaCustomAction(a.action, a.name?.toString().orEmpty(), customIcon(c.packageName, a.icon))
        }

        fun emit(colors: Pair<Color?, Color?>) {
            IslandController.setOngoing(
                MediaOngoing(
                    title = title,
                    artist = artist,
                    art = art,
                    playing = playing,
                    durationMs = durationMs,
                    positionMs = st.position,
                    positionAt = if (st.lastPositionUpdateTime > 0) st.lastPositionUpdateTime else SystemClock.elapsedRealtime(),
                    speed = if (st.playbackSpeed == 0f) 1f else st.playbackSpeed,
                    accent = colors.first,
                    accent2 = colors.second,
                    pkg = c.packageName,
                    appLabel = label,
                    lyrics = lyrics,
                    customActions = custom,
                    trackId = id,
                )
            )
        }

        if (art != null && art !== lastArt && Settings.playerCoverColors.get()) {
            lastArt = art
            emit(lastColors)
            worker.execute {
                val p = runCatching { Palette.from(art).maximumColorCount(12).generate() }.getOrNull()
                val a = p?.let { (it.vibrantSwatch ?: it.lightVibrantSwatch ?: it.dominantSwatch)?.rgb }
                val b = p?.let { (it.darkVibrantSwatch ?: it.mutedSwatch ?: it.darkMutedSwatch)?.rgb }
                val colors = (a?.let { Color(it) }) to (b?.let { Color(it) })
                main.post { lastColors = colors; if (active === c) publish(c) }
            }
        } else {
            if (art == null) lastColors = null to null
            emit(lastColors)
        }

        main.removeCallbacks(removePaused)
        if (!playing) main.postDelayed(removePaused, Settings.playerCloseDelay.get().coerceAtLeast(1) * 1000L)
    }

    fun playPause() {
        val c = active ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }

    private var trackId = 0L
    private var trackPkg: String? = null
    private var trackTitle = ""
    private var trackArtist = ""
    private var trackAlbum = ""
    private var trackDuration = -1L
    private var trackPos = 0L
    private val labelCache = HashMap<String, String>()

    private val iconCache = HashMap<String, Bitmap?>()

    /** A custom action's icon lives in the player's own resources. */
    private fun customIcon(pkg: String, res: Int): Bitmap? = iconCache.getOrPut("$pkg:$res") {
        val ctx = appContext ?: return null
        runCatching {
            val d = ctx.packageManager.getResourcesForApplication(pkg).getDrawable(res, null)
            d.toBitmap(72, 72)
        }.getOrNull()
    }

    /** Presses one of the player's own buttons (like, shuffle...). */
    fun custom(action: String) {
        val c = active ?: return
        runCatching { c.transportControls.sendCustomAction(action, null) }
    }

    /** Sends a re-published card, e.g. once lyrics arrive. */
    fun refresh() { active?.let { publish(it) } }

    fun next() { active?.transportControls?.skipToNext() }
    fun previous() { active?.transportControls?.skipToPrevious() }
    fun seekTo(ms: Long) { active?.transportControls?.seekTo(ms) }
    fun sessionActivity(): PendingIntent? = active?.sessionActivity
}
