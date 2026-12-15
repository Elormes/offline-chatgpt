package com.pocket.assistant.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/** One song on the phone. */
data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val seconds: Long,
) {
    val uri: Uri
        get() = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI.buildUpon()
            .appendPath(id.toString())
            .build()

    val label: String
        get() = if (artist.isBlank()) title else "$title by $artist"
}

/**
 * Plays songs from the phone storage. One player for the whole app, so the
 * music goes on when the screen changes.
 */
object MusicPlayer {

    private var player: MediaPlayer? = null
    private var queue: List<Track> = emptyList()
    private var index = 0
    private var focusRequest: AudioFocusRequest? = null
    private var audioManager: AudioManager? = null

    val current: Track?
        get() = queue.getOrNull(index)

    val isPlaying: Boolean
        get() = player?.isPlaying == true

    fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    fun hasPermission(context: Context): Boolean {
        val name = permissions().first()
        return context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
    }

    /** All songs on the phone. Empty when the app may not read the storage. */
    fun tracks(context: Context): List<Track> {
        if (!hasPermission(context)) return emptyList()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
        )
        val found = ArrayList<Track>()
        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0",
                null,
                "${MediaStore.Audio.Media.TITLE} ASC",
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                while (cursor.moveToNext()) {
                    val title = cursor.getString(titleColumn) ?: continue
                    found.add(
                        Track(
                            id = cursor.getLong(idColumn),
                            title = title,
                            artist = cursor.getString(artistColumn) ?: "",
                            album = cursor.getString(albumColumn) ?: "",
                            seconds = cursor.getLong(durationColumn) / 1000,
                        )
                    )
                }
            }
        } catch (error: Exception) {
            return emptyList()
        }
        return found
    }

    /** Plays [list] from [start]. Returns false when the phone cannot play it. */
    fun play(context: Context, list: List<Track>, start: Int): Boolean {
        if (list.isEmpty()) return false
        stop()
        queue = list
        index = start.coerceIn(0, list.size - 1)
        return startCurrent(context)
    }

    private fun startCurrent(context: Context): Boolean {
        val track = current ?: return false
        takeFocus(context)
        return try {
            val created = MediaPlayer()
            created.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            created.setDataSource(context, track.uri)
            created.setOnCompletionListener { next(context) }
            created.setOnErrorListener { _, _, _ ->
                stop()
                true
            }
            created.prepare()
            created.start()
            player = created
            true
        } catch (error: Exception) {
            player = null
            false
        }
    }

    fun pause() {
        try {
            player?.takeIf { it.isPlaying }?.pause()
        } catch (error: Exception) {
            // Nothing to pause.
        }
    }

    fun resume(): Boolean {
        val current = player ?: return false
        return try {
            current.start()
            true
        } catch (error: Exception) {
            false
        }
    }

    fun next(context: Context): Boolean {
        if (queue.isEmpty()) return false
        index = (index + 1) % queue.size
        return startCurrent(context)
    }

    fun previous(context: Context): Boolean {
        if (queue.isEmpty()) return false
        index = if (index - 1 < 0) queue.size - 1 else index - 1
        return startCurrent(context)
    }

    fun stop() {
        try {
            player?.release()
        } catch (error: Exception) {
            // Already gone.
        }
        player = null
        dropFocus()
    }

    private fun takeFocus(context: Context) {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioManager = manager
        if (Build.VERSION.SDK_INT < 26) {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            return
        }
        val request = focusRequest ?: AudioFocusRequest
            .Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .build()
            .also { focusRequest = it }
        manager.requestAudioFocus(request)
    }

    private fun dropFocus() {
        val manager = audioManager ?: return
        if (Build.VERSION.SDK_INT < 26) {
            @Suppress("DEPRECATION")
            manager.abandonAudioFocus(null)
            return
        }
        val request = focusRequest ?: return
        manager.abandonAudioFocusRequest(request)
    }
}
