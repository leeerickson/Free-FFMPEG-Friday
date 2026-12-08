package com.freeffmpegfriday.srtcamera

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import android.util.Size

/** Everything the user can change, saved in SharedPreferences. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("srt_camera", Context.MODE_PRIVATE)

    var host: String
        get() = prefs.getString("host", "") ?: ""
        set(v) = prefs.edit().putString("host", v).apply()
    var port: Int
        get() = prefs.getInt("port", 9000)
        set(v) = prefs.edit().putInt("port", v).apply()
    var streamId: String
        get() = prefs.getString("stream_id", "") ?: ""
        set(v) = prefs.edit().putString("stream_id", v).apply()
    var passphrase: String
        get() = prefs.getString("passphrase", "") ?: ""
        set(v) = prefs.edit().putString("passphrase", v).apply()
    var latencyMs: Int
        get() = prefs.getInt("latency", 500)
        set(v) = prefs.edit().putInt("latency", v).apply()

    var resolution: String
        get() = prefs.getString("resolution", "1280x720") ?: "1280x720"
        set(v) = prefs.edit().putString("resolution", v).apply()
    var fps: Int
        get() = prefs.getInt("fps", 30)
        set(v) = prefs.edit().putInt("fps", v).apply()
    var videoKbps: Int
        get() = prefs.getInt("video_kbps", 4000)
        set(v) = prefs.edit().putInt("video_kbps", v).apply()
    var codec: String
        get() = prefs.getString("codec", CODECS[0]) ?: CODECS[0]
        set(v) = prefs.edit().putString("codec", v).apply()
    var orientation: String
        get() = prefs.getString("orientation", ORIENTATIONS[0]) ?: ORIENTATIONS[0]
        set(v) = prefs.edit().putString("orientation", v).apply()
    var adaptive: Boolean
        get() = prefs.getBoolean("adaptive", true)
        set(v) = prefs.edit().putBoolean("adaptive", v).apply()

    var audioKbps: Int
        get() = prefs.getInt("audio_kbps", 128)
        set(v) = prefs.edit().putInt("audio_kbps", v).apply()
    var reconnect: Boolean
        get() = prefs.getBoolean("reconnect", true)
        set(v) = prefs.edit().putBoolean("reconnect", v).apply()

    /** "back" or "front": the camera to open next time. */
    var facing: String
        get() = prefs.getString("facing", "back") ?: "back"
        set(v) = prefs.edit().putString("facing", v).apply()

    val size: Size
        get() = resolution.split("x").let { Size(it[0].toInt(), it[1].toInt()) }
    val mimeType: String
        get() = if (codec == CODECS[1]) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
    val portrait: Boolean
        get() = orientation == ORIENTATIONS[1]

    /** srt://host:port with the passphrase hidden, for the on-screen label. */
    fun destinationLabel(): String {
        if (host.isBlank()) return "No destination yet. Tap ⚙ to add one."
        val sid = if (streamId.isNotBlank()) " · id ${streamId}" else ""
        val enc = if (passphrase.isNotBlank()) " · encrypted" else ""
        return "srt://$host:$port$sid$enc"
    }

    companion object {
        val RESOLUTIONS = listOf("640x360", "854x480", "1280x720", "1920x1080", "2560x1440", "3840x2160")
        val FPS = listOf(24, 25, 30, 50, 60)
        val CODECS = listOf("H.264 (most compatible)", "H.265 / HEVC (smaller, needs support)")
        val ORIENTATIONS = listOf("Landscape", "Portrait (vertical video)")
    }
}

/** Fields parsed from an srt:// URL such as the ones the desktop app or a server shows. */
data class ParsedSrtUrl(
    val host: String,
    val port: Int?,
    val streamId: String?,
    val passphrase: String?,
    val latencyMs: Int?,
)

fun parseSrtUrl(text: String): ParsedSrtUrl? {
    val t = text.trim()
    if (!t.startsWith("srt://", ignoreCase = true)) return null
    val uri = try { Uri.parse(t) } catch (_: Exception) { return null }
    val host = uri.host ?: return null
    val port = uri.port.takeIf { it in 1..65535 }
    fun q(name: String) = try { uri.getQueryParameter(name) } catch (_: Exception) { null }
    // FFmpeg URLs give latency in microseconds, srt-live-transmit in milliseconds.
    val latency = q("latency")?.toLongOrNull()?.let { if (it > 20_000) (it / 1000).toInt() else it.toInt() }
    return ParsedSrtUrl(
        host = host,
        port = port,
        streamId = q("streamid"),
        passphrase = q("passphrase"),
        latencyMs = latency,
    )
}
