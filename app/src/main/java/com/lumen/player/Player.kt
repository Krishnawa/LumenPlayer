package com.lumen.player

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.*
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.*

data class Song(val id: Long, val title: String, val artist: String, val durationMs: Long,
    val album: String, val track: Int) {
    val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
}

/** Playback state and queue. All public functions are called on the main thread. */
object Player {
    var songs by mutableStateOf(listOf<Song>())
    var current by mutableStateOf<Song?>(null); private set
    var playing by mutableStateOf(false); private set
    var status by mutableStateOf("")
    var bitPerfect by mutableStateOf(true); private set
    var onChange: () -> Unit = {}

    var queue by mutableStateOf(listOf<Song>()); private set
    var repeatOne by mutableStateOf(false)
    var sleepMinutes by mutableStateOf(0); private set
    private val sleep = Runnable { pause(); sleepMinutes = 0 }
    private var engine: AudioEngine? = null
    private var generation = 0
    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var focus: AudioFocusRequest? = null

    val positionMs: Long get() = engine?.positionMs ?: 0

    fun init(context: Context) { app = context.applicationContext }

    fun scan() {
        val result = mutableListOf<Song>()
        val m = MediaStore.Audio.Media.MIME_TYPE
        app.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.TRACK),
            "$m IN (?,?,?,?)", arrayOf("audio/flac", "audio/x-wav", "audio/wav", "audio/x-flac"),
            MediaStore.Audio.Media.TITLE
        )?.use { c ->
            while (c.moveToNext()) result += Song(c.getLong(0), c.getString(1) ?: "Unknown",
                c.getString(2) ?: "Unknown artist", c.getLong(3),
                c.getString(4) ?: "Unknown album", c.getInt(5))
        }
        songs = result
    }

    fun play(song: Song, list: List<Song>) {
        queue = list
        if (!requestFocus()) return
        start(song, 0, false)
        app.startForegroundService(Intent(app, PlaybackService::class.java))
    }

    private fun start(song: Song, fromMs: Long, paused: Boolean) {
        engine?.stop()
        val mine = ++generation
        current = song
        playing = !paused
        status = ""
        engine = AudioEngine(app, song.uri, bitPerfect, fromMs, paused,
            onStatus = { s -> main.post { if (mine == generation) status = s } },
            onEnd = { error ->
                main.post {
                    if (mine != generation) return@post
                    if (error != null) { status = error; playing = false; engine = null; onChange() }
                    else if (repeatOne) start(song, 0, false)
                    else if (queue.indexOf(song) < queue.lastIndex) skip(1)
                    else { playing = false; engine = null; onChange() }
                }
            })
        onChange()
    }

    fun pause() { engine?.paused = true; playing = false; onChange() }

    fun resume() {
        val song = current ?: return
        if (!requestFocus()) return
        val e = engine
        if (e == null) start(song, 0, false) else { e.paused = false; playing = true; onChange() }
    }

    fun toggle() = if (playing) pause() else resume()
    fun seek(ms: Long) { engine?.seek(ms) }

    fun skip(step: Int) {
        val i = queue.indexOf(current)
        val next = queue.getOrNull(i + step) ?: return
        start(next, 0, !playing)
    }

    fun changeMode(perfect: Boolean) {
        if (perfect == bitPerfect) return
        bitPerfect = perfect
        // Pause on a mode change: the volume behaviour may differ.
        val song = current ?: return
        if (engine != null) start(song, positionMs, true)
    }

    /** Shuffles what comes after the current song. */
    fun shuffle() {
        val i = queue.indexOf(current)
        if (i >= 0) queue = queue.take(i + 1) + queue.drop(i + 1).shuffled()
    }

    fun sleepAfter(minutes: Int) {
        main.removeCallbacks(sleep)
        sleepMinutes = minutes
        if (minutes > 0) main.postDelayed(sleep, minutes * 60_000L)
    }

    private fun requestFocus(): Boolean {
        val audio = app.getSystemService(AudioManager::class.java)
        val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener({ if (it < 0) pause() }, main)
            .build().also { focus = it }
        return audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }
}
