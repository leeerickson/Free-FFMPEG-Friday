package com.freeffmpegfriday.srtcamera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.util.Range
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.freeffmpegfriday.srtcamera.databinding.ActivityMainBinding
import com.freeffmpegfriday.srtcamera.databinding.DialogSettingsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.thibaultbee.streampack.core.configuration.BitrateRegulatorConfig
import io.github.thibaultbee.streampack.core.elements.metrics.WithEndpointMetrics
import io.github.thibaultbee.streampack.core.elements.metrics.metricsFlow
import io.github.thibaultbee.streampack.core.elements.metrics.writtenBitrateInBps
import io.github.thibaultbee.streampack.core.elements.sources.audio.audiorecord.MicrophoneSourceFactory
import io.github.thibaultbee.streampack.core.elements.sources.video.camera.CameraSourceFactory
import io.github.thibaultbee.streampack.core.elements.sources.video.camera.ICameraSource
import io.github.thibaultbee.streampack.core.elements.sources.video.camera.extensions.backCameras
import io.github.thibaultbee.streampack.core.elements.sources.video.camera.extensions.cameraManager
import io.github.thibaultbee.streampack.core.elements.sources.video.camera.extensions.defaultCameraId
import io.github.thibaultbee.streampack.core.elements.sources.video.camera.extensions.frontCameras
import io.github.thibaultbee.streampack.core.elements.sources.video.camera.extensions.isBackCamera
import io.github.thibaultbee.streampack.core.elements.utils.extensions.displayRotation
import io.github.thibaultbee.streampack.core.interfaces.setCameraId
import io.github.thibaultbee.streampack.core.streamers.single.AudioConfig
import io.github.thibaultbee.streampack.core.streamers.single.IAudioSingleStreamer
import io.github.thibaultbee.streampack.core.streamers.single.IVideoSingleStreamer
import io.github.thibaultbee.streampack.core.streamers.single.SingleStreamer
import io.github.thibaultbee.streampack.core.streamers.single.VideoConfig
import io.github.thibaultbee.streampack.core.streamers.single.VideoOnlySingleStreamer
import io.github.thibaultbee.streampack.core.utils.extensions.isClosedException
import io.github.thibaultbee.streampack.ext.srt.configuration.mediadescriptor.SrtMediaDescriptor
import io.github.thibaultbee.streampack.ext.srt.regulator.controllers.intervalSrtBitrateRegulatorControllerFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var settings: Settings

    private var streamer: IVideoSingleStreamer? = null
    private var streamerJobs = mutableListOf<Job>()

    /** The user pressed GO LIVE and hasn't pressed STOP. */
    private var wantLive = false
    private var isStreaming = false
    private var connectJob: Job? = null
    private var retryCount = 0
    /** A reconnect countdown is running. */
    private var retrying = false
    private var liveSinceMs = 0L
    private var micMuted = false
    private var lastStats = ""
    /** Debug builds only: go live as soon as the camera is ready (used by the CI test). */
    private var autoStart = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasPermission(Manifest.permission.CAMERA)) {
                createStreamer()
            } else {
                showCameraPermissionHelp()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        settings = Settings(this)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, b.root).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        applyOrientation()

        b.liveButton.setOnClickListener { if (wantLive) stopLive() else goLive() }
        b.switchButton.setOnClickListener { switchCamera() }
        b.micButton.setOnClickListener { toggleMic() }
        b.settingsButton.setOnClickListener {
            if (wantLive) toast("Stop streaming to change settings") else showSettings()
        }

        applyTestExtras()
        showOffline()
        startTicker()

        if (settings.host.isBlank()) showSettings()
    }

    override fun onStart() {
        super.onStart()
        if (hasPermission(Manifest.permission.CAMERA)) {
            createStreamer()
        } else {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
        }
    }

    override fun onStop() {
        // Android takes the camera away from apps in the background, so stop cleanly.
        if (wantLive) {
            toast("Stream stopped: the app went to the background")
        }
        stopLive(silent = true)
        releaseStreamer()
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val s = streamer ?: return
        lifecycleScope.launch {
            try {
                s.setTargetRotation(displayRotation)
            } catch (t: Throwable) {
                Log.w(TAG, "setTargetRotation failed", t)
            }
        }
    }

    // ---------------------------------------------------------------- streamer

    private fun hasPermission(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun createStreamer() {
        if (streamer != null) return
        val withMic = hasPermission(Manifest.permission.RECORD_AUDIO)
        val s: IVideoSingleStreamer = if (withMic) {
            SingleStreamer(applicationContext, defaultRotation = displayRotation)
        } else {
            VideoOnlySingleStreamer(applicationContext, defaultRotation = displayRotation)
        }
        streamer = s
        b.micButton.isEnabled = withMic
        b.micButton.alpha = if (withMic) 1f else 0.4f

        streamerJobs += lifecycleScope.launch {
            try {
                s.setVideoSource(CameraSourceFactory(initialCameraId()))
                if (s is IAudioSingleStreamer) {
                    s.setAudioSource(MicrophoneSourceFactory())
                    s.audioInput?.isMuted = micMuted
                }
                applyConfig(s)
                b.preview.setVideoSourceProvider(s)
                if (autoStart) {
                    autoStart = false
                    goLive()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Camera setup failed", t)
                showError("Camera setup failed: ${t.message ?: t.javaClass.simpleName}")
            }
        }

        streamerJobs += lifecycleScope.launch {
            s.isStreamingFlow.collect { streaming ->
                isStreaming = streaming
                if (streaming) {
                    retryCount = 0
                    liveSinceMs = System.currentTimeMillis()
                    showLive()
                } else if (!wantLive) {
                    showOffline()
                } else if (!retrying && connectJob?.isActive != true) {
                    onConnectionProblem("Connection lost")
                }
            }
        }

        streamerJobs += lifecycleScope.launch {
            s.throwableFlow.filterNotNull().collect { t ->
                Log.w(TAG, "Streamer error", t)
                if (wantLive) {
                    val why = if (t.isClosedException) "Connection lost" else (t.message ?: t.javaClass.simpleName)
                    onConnectionProblem(why)
                }
            }
        }

        streamerJobs += lifecycleScope.launch {
            val metrics = s.endpoint as? WithEndpointMetrics<*> ?: return@launch
            try {
                metrics.metricsFlow().collect { m ->
                    val mbps = m.instant.writtenBitrateInBps / 1_000_000.0
                    val lost = m.cumulative.packetsWriteDropped + m.cumulative.packetsWriteLost
                    val total = m.cumulative.packetsWritten + lost
                    val pct = if (total == 0L) 0.0 else lost * 100.0 / total
                    lastStats = String.format(
                        Locale.US, "%.2f Mbps · lost %d (%.2f%%)", mbps, lost, pct
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "Metrics unavailable", t)
            }
        }
    }

    private fun releaseStreamer() {
        streamerJobs.forEach { it.cancel() }
        streamerJobs.clear()
        val s = streamer ?: return
        streamer = null
        lifecycleScope.launch(NonCancellable) {
            try {
                b.preview.setVideoSourceProvider(null)
            } catch (t: Throwable) {
                Log.w(TAG, "detach preview failed", t)
            }
            try {
                s.release()
            } catch (t: Throwable) {
                Log.w(TAG, "release failed", t)
            }
        }
    }

    private fun initialCameraId(): String {
        val cm = cameraManager
        val ids = if (settings.facing == "front") cm.frontCameras else cm.backCameras
        return ids.firstOrNull() ?: defaultCameraId
    }

    private suspend fun applyConfig(s: IVideoSingleStreamer) {
        val video = VideoConfig(
            mimeType = settings.mimeType,
            startBitrate = settings.videoKbps * 1000,
            resolution = settings.size,
            fps = settings.fps,
        )
        try {
            s.setVideoConfig(video)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // Most often: this camera can't do the chosen frame rate or codec.
            Log.w(TAG, "Video settings rejected, falling back", t)
            showError("This phone can't use ${settings.size.width}x${settings.size.height} ${settings.fps} fps ${if (settings.codec == Settings.CODECS[1]) "H.265" else "H.264"}. Using 720p 30 fps H.264.")
            s.setVideoConfig(VideoConfig(startBitrate = settings.videoKbps * 1000, resolution = android.util.Size(1280, 720), fps = 30))
        }
        if (s is IAudioSingleStreamer) {
            s.setAudioConfig(AudioConfig(startBitrate = settings.audioKbps * 1000))
        }
        s.setTargetRotation(displayRotation)
    }

    // ---------------------------------------------------------------- live

    private fun goLive() {
        if (settings.host.isBlank()) {
            showSettings()
            return
        }
        if (streamer == null) {
            toast("The camera isn't ready yet")
            return
        }
        wantLive = true
        retryCount = 0
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        connect()
    }

    private fun connect() {
        val s = streamer ?: return
        connectJob?.cancel()
        connectJob = lifecycleScope.launch {
            showConnecting(if (retryCount == 0) "CONNECTING…" else "RECONNECTING…")
            try {
                val descriptor = SrtMediaDescriptor(
                    host = settings.host.trim(),
                    port = settings.port,
                    streamId = settings.streamId.ifBlank { null },
                    passPhrase = settings.passphrase.ifBlank { null },
                    latency = settings.latencyMs,
                    connectionTimeout = 5000,
                )
                s.startStream(descriptor)
                if (settings.adaptive) {
                    val max = settings.videoKbps * 1000
                    val min = minOf(300_000, max)
                    s.bitrateRegulatorControllerFactory = intervalSrtBitrateRegulatorControllerFactory(
                        bitrateRegulatorConfig = BitrateRegulatorConfig(
                            videoBitrateRange = Range(min, max),
                            audioBitrateRange = Range(settings.audioKbps * 1000, settings.audioKbps * 1000),
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "startStream failed", t)
                onConnectionProblem(t.message ?: t.javaClass.simpleName)
            }
        }
    }

    /** Retry with back-off while the user still wants to be live. */
    private fun onConnectionProblem(reason: String) {
        if (!wantLive || retrying) return
        val s = streamer
        if (!settings.reconnect) {
            stopLive(silent = true)
            showError("Stream stopped: $reason")
            return
        }
        connectJob?.cancel()
        retrying = true
        connectJob = lifecycleScope.launch {
            try {
                s?.stopStream()
                s?.close()
            } catch (_: Throwable) {
            }
            retryCount++
            val wait = minOf(10, 1 shl minOf(retryCount, 4)) // 2, 4, 8, 10, 10… seconds
            for (left in wait downTo 1) {
                showConnecting("RETRY IN ${left}s")
                b.infoText.text = "$reason\n${settings.destinationLabel()}"
                delay(1000)
            }
            retrying = false
            if (wantLive) connect()
        }
    }

    private fun stopLive(silent: Boolean = false) {
        val wasLive = wantLive
        wantLive = false
        retrying = false
        connectJob?.cancel()
        connectJob = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val s = streamer
        if (s != null && wasLive) {
            lifecycleScope.launch {
                try {
                    s.stopStream()
                    s.close()
                } catch (t: Throwable) {
                    Log.w(TAG, "stopStream failed", t)
                }
            }
        }
        showOffline()
        if (!silent && wasLive) toast("Stream stopped")
    }

    private fun switchCamera() {
        val s = streamer ?: return
        lifecycleScope.launch {
            try {
                val cm = cameraManager
                val source = s.videoInput.sourceFlow.value
                val toFront = source !is ICameraSource || cm.isBackCamera(source.cameraId)
                val ids = if (toFront) cm.frontCameras else cm.backCameras
                if (ids.isEmpty()) {
                    toast(if (toFront) "No front camera" else "No rear camera")
                    return@launch
                }
                s.setCameraId(ids[0])
                settings.facing = if (toFront) "front" else "back"
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                showError("Couldn't switch camera: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    private fun toggleMic() {
        val s = streamer as? IAudioSingleStreamer ?: return
        micMuted = !micMuted
        s.audioInput?.isMuted = micMuted
        b.micButton.setImageResource(if (micMuted) R.drawable.ic_mic_off else R.drawable.ic_mic)
        b.micButton.imageTintList =
            ColorStateList.valueOf(if (micMuted) getColor(R.color.live) else 0xFFFFFFFF.toInt())
        toast(if (micMuted) "Microphone muted" else "Microphone on")
    }

    // ---------------------------------------------------------------- UI state

    private fun startTicker() {
        lifecycleScope.launch {
            while (isActive) {
                if (wantLive && isStreaming) {
                    val secs = (System.currentTimeMillis() - liveSinceMs) / 1000
                    b.statusText.text = String.format(
                        Locale.US, "LIVE  %02d:%02d:%02d", secs / 3600, (secs / 60) % 60, secs % 60
                    )
                    b.infoText.text = "${settings.destinationLabel()}\n$lastStats"
                }
                delay(500)
            }
        }
    }

    private fun showOffline() {
        setStatus("OFFLINE", R.color.muted)
        b.liveButton.text = getString(R.string.go_live)
        b.liveButton.isSelected = false
        b.liveButton.setTextColor(0xFFFFFFFF.toInt())
        b.settingsButton.alpha = 1f
        b.infoText.text = "${settings.destinationLabel()}\n${videoSummary()}"
    }

    private fun showConnecting(label: String) {
        setStatus(label, R.color.warn)
        b.liveButton.text = getString(R.string.stop)
        b.liveButton.isSelected = true
        b.liveButton.setTextColor(getColor(R.color.live))
        b.settingsButton.alpha = 0.4f
        b.infoText.text = "${settings.destinationLabel()}\n${videoSummary()}"
    }

    private fun showLive() {
        setStatus("LIVE", R.color.live)
        b.liveButton.text = getString(R.string.stop)
        b.liveButton.isSelected = true
        b.liveButton.setTextColor(getColor(R.color.live))
        b.settingsButton.alpha = 0.4f
    }

    private fun setStatus(text: String, color: Int) {
        b.statusText.text = text
        b.statusDot.imageTintList = ColorStateList.valueOf(getColor(color))
    }

    private fun videoSummary(): String {
        val codec = if (settings.codec == Settings.CODECS[1]) "H.265" else "H.264"
        val o = if (settings.portrait) " · portrait" else ""
        return "${settings.resolution} ${settings.fps}fps $codec ${settings.videoKbps} kbps$o"
    }

    private fun applyOrientation() {
        requestedOrientation = if (settings.portrait) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun showError(msg: String) {
        if (isFinishing || isDestroyed) return
        MaterialAlertDialogBuilder(this)
            .setTitle("SRT Camera")
            .setMessage(msg)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showCameraPermissionHelp() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Camera access needed")
            .setMessage("SRT Camera needs the camera to stream. The microphone is optional.")
            .setPositiveButton("Open settings") { _, _ ->
                startActivity(
                    Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.fromParts("package", packageName, null))
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Debug builds accept the destination from the launch intent, so CI can run
     * `adb shell am start -n ... --es srt_host 10.0.2.2 --ei srt_port 9000 --ez autostart true`.
     */
    private fun applyTestExtras() {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val extras = intent?.extras ?: return
        if (!debuggable || !extras.containsKey("srt_host")) return
        settings.host = extras.getString("srt_host") ?: return
        settings.port = extras.getInt("srt_port", settings.port)
        extras.getString("srt_streamid")?.let { settings.streamId = it }
        extras.getString("srt_passphrase")?.let { settings.passphrase = it }
        if (extras.containsKey("srt_latency")) settings.latencyMs = extras.getInt("srt_latency")
        extras.getString("resolution")?.let { settings.resolution = it }
        autoStart = extras.getBoolean("autostart", false)
    }

    // ---------------------------------------------------------------- settings dialog

    private fun showSettings() {
        val d = DialogSettingsBinding.inflate(LayoutInflater.from(this))
        d.host.setText(settings.host)
        d.port.setText(settings.port.toString())
        d.streamId.setText(settings.streamId)
        d.passphrase.setText(settings.passphrase)
        d.latency.setText(settings.latencyMs.toString())
        d.bitrate.setText(settings.videoKbps.toString())
        d.audioBitrate.setText(settings.audioKbps.toString())
        d.adaptive.isChecked = settings.adaptive
        d.reconnect.isChecked = settings.reconnect
        fill(d.resolution, Settings.RESOLUTIONS, settings.resolution)
        fill(d.fps, Settings.FPS.map { "$it fps" }, "${settings.fps} fps")
        fill(d.codec, Settings.CODECS, settings.codec)
        fill(d.orientation, Settings.ORIENTATIONS, settings.orientation)

        d.srtUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val p = parseSrtUrl(s?.toString() ?: "") ?: return
                d.host.setText(p.host)
                p.port?.let { d.port.setText(it.toString()) }
                d.streamId.setText(p.streamId ?: "")
                p.passphrase?.let { d.passphrase.setText(it) }
                p.latencyMs?.let { d.latency.setText(it.toString()) }
            }
        })

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Stream settings")
            .setView(d.root)
            .setPositiveButton("Save", null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (saveSettings(d)) dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun fill(spinner: Spinner, items: List<String>, current: String) {
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        spinner.setSelection(items.indexOf(current).coerceAtLeast(0))
    }

    /** Validates the form; shows an error on the first bad field and returns false. */
    private fun saveSettings(d: DialogSettingsBinding): Boolean {
        val host = d.host.text.toString().trim()
        val port = d.port.text.toString().toIntOrNull()
        val pass = d.passphrase.text.toString()
        val latency = d.latency.text.toString().toIntOrNull()
        val kbps = d.bitrate.text.toString().toIntOrNull()
        val akbps = d.audioBitrate.text.toString().toIntOrNull()
        when {
            host.isEmpty() || host.contains(' ') || host.contains("://") -> {
                d.host.error = "Enter a host name or IP address, for example 192.168.1.20"; return false
            }
            port == null || port !in 1..65535 -> { d.port.error = "1–65535"; return false }
            pass.isNotEmpty() && pass.length !in 10..79 -> {
                d.passphrase.error = "SRT passphrases are 10–79 characters"; return false
            }
            latency == null || latency !in 20..8000 -> { d.latency.error = "20–8000 ms"; return false }
            kbps == null || kbps !in 200..50_000 -> { d.bitrate.error = "200–50000 kbps"; return false }
            akbps == null || akbps !in 32..320 -> { d.audioBitrate.error = "32–320 kbps"; return false }
        }
        settings.host = host
        settings.port = port!!
        settings.streamId = d.streamId.text.toString().trim()
        settings.passphrase = pass
        settings.latencyMs = latency!!
        settings.videoKbps = kbps!!
        settings.audioKbps = akbps!!
        settings.resolution = Settings.RESOLUTIONS[d.resolution.selectedItemPosition]
        settings.fps = Settings.FPS[d.fps.selectedItemPosition]
        settings.codec = Settings.CODECS[d.codec.selectedItemPosition]
        settings.orientation = Settings.ORIENTATIONS[d.orientation.selectedItemPosition]
        settings.adaptive = d.adaptive.isChecked
        settings.reconnect = d.reconnect.isChecked

        applyOrientation()
        streamer?.let { s ->
            lifecycleScope.launch {
                try {
                    applyConfig(s)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    showError("Couldn't apply settings: ${t.message ?: t.javaClass.simpleName}")
                }
            }
        }
        showOffline()
        return true
    }

    companion object {
        private const val TAG = "SRTCamera"
    }
}
