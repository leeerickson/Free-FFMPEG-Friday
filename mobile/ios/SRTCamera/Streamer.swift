@preconcurrency import AVFoundation
import HaishinKit
import SRTHaishinKit
import SwiftUI
import VideoToolbox

/// Owns the camera/microphone mixer and the SRT connection.
@MainActor
final class Streamer: ObservableObject {
    enum State: Equatable {
        case offline
        case connecting
        case live
        case retrying(seconds: Int, reason: String)
    }

    @Published private(set) var state: State = .offline
    @Published private(set) var liveSince = Date()
    @Published private(set) var stats = ""
    @Published private(set) var micMuted = false
    @Published private(set) var usingFrontCamera = false
    @Published var errorMessage: String?

    let preview = MTHKView(frame: .zero)

    private let mixer = MediaMixer()
    private var connection: SRTConnection?
    private var stream: SRTStream?
    private var wantLive = false
    private var retryCount = 0
    private var connectTask: Task<Void, Never>?
    private var watchdog: Task<Void, Never>?
    private var started = false
    private var testSignal: TestSignal?
    private var settings = StreamSettings.load()

    /// CI test mode: no camera (the iOS Simulator has none), a generated test pattern instead.
    static let useTestSignal = UserDefaults.standard.bool(forKey: "testSignal")

    var isActive: Bool { wantLive }

    // MARK: capture

    func start(with settings: StreamSettings) {
        self.settings = settings
        guard !started else { return }
        started = true
        preview.videoGravity = .resizeAspect
        Task {
            configureAudioSession()
            await mixer.addOutput(preview)
            await applyCaptureSettings()
            if Self.useTestSignal {
                let signal = TestSignal()
                testSignal = signal
                signal.start(mixer: mixer)
            } else {
                usingFrontCamera = settings.useFrontCamera
                await attachCamera(front: usingFrontCamera)
                do {
                    try await mixer.attachAudio(AVCaptureDevice.default(for: .audio))
                } catch {
                    errorMessage = "Microphone unavailable: \(error.localizedDescription). Streaming video only."
                }
            }
            await mixer.startRunning()
        }
    }

    private func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playAndRecord, mode: .videoRecording, options: [.defaultToSpeaker, .allowBluetoothHFP])
            try session.setActive(true)
        } catch {
            print("Audio session: \(error)")
        }
    }

    private func attachCamera(front: Bool) async {
        let position: AVCaptureDevice.Position = front ? .front : .back
        guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position) else {
            errorMessage = front ? "No front camera." : "No rear camera."
            return
        }
        do {
            try await mixer.attachVideo(device, track: 0) { unit in
                unit.isVideoMirrored = false
            }
        } catch {
            errorMessage = "Camera unavailable: \(error.localizedDescription)"
        }
    }

    /// Orientation, capture size and frame rate: applied when idle.
    func applyCaptureSettings() async {
        let portrait = settings.orientation == .portrait
        await mixer.setVideoOrientation(portrait ? .portrait : .landscapeRight)
        let preset: AVCaptureSession.Preset
        switch settings.resolution {
        case .p2160: preset = .hd4K3840x2160
        case .p1080: preset = .hd1920x1080
        default: preset = .hd1280x720
        }
        await mixer.setSessionPreset(preset)
        do {
            try await mixer.setFrameRate(Float64(settings.fps))
        } catch {
            errorMessage = "This camera can't do \(settings.fps) fps. Using 30 fps."
            try? await mixer.setFrameRate(30)
        }
    }

    func update(settings new: StreamSettings) {
        settings = new
        Task { await applyCaptureSettings() }
    }

    func switchCamera() {
        guard !Self.useTestSignal else { return }
        usingFrontCamera.toggle()
        settings.useFrontCamera = usingFrontCamera
        var saved = StreamSettings.load()
        saved.useFrontCamera = usingFrontCamera
        saved.save()
        Task { await attachCamera(front: usingFrontCamera) }
    }

    func toggleMic() {
        micMuted.toggle()
        let muted = micMuted
        Task {
            var s = await mixer.audioMixerSettings
            var track = s.tracks[0] ?? .init()
            track.isMuted = muted
            s.tracks[0] = track
            await mixer.setAudioMixerSettings(s)
        }
    }

    // MARK: live

    func goLive() {
        guard settings.validationError() == nil else { return }
        wantLive = true
        retryCount = 0
        UIApplication.shared.isIdleTimerDisabled = true
        connect()
    }

    func stop() {
        wantLive = false
        connectTask?.cancel()
        connectTask = nil
        UIApplication.shared.isIdleTimerDisabled = false
        state = .offline
        stats = ""
        Task { await teardown() }
    }

    private func connect() {
        connectTask?.cancel()
        connectTask = Task {
            state = .connecting
            await teardown()
            let s = settings
            let conn = SRTConnection()
            let st = SRTStream(connection: conn)
            do {
                let portrait = s.orientation == .portrait
                let size = portrait
                    ? CGSize(width: s.resolution.height, height: s.resolution.width)
                    : CGSize(width: s.resolution.width, height: s.resolution.height)
                var video = VideoCodecSettings(
                    videoSize: size,
                    bitRate: s.videoKbps * 1000,
                    profileLevel: s.codec == .hevc
                        ? kVTProfileLevel_HEVC_Main_AutoLevel as String
                        : kVTProfileLevel_H264_High_AutoLevel as String,
                    maxKeyFrameIntervalDuration: 2,
                    expectedFrameRate: Double(s.fps),
                    codec: s.codec == .hevc ? .hevc : .h264
                )
                video.bitRateMode = .average
                try await st.setVideoSettings(video)
                try await st.setAudioSettings(AudioCodecSettings(bitRate: s.audioKbps * 1000))
                if s.adaptive {
                    await st.setBitRateStrategy(StreamVideoAdaptiveBitRateStrategy(mamimumVideoBitrate: s.videoKbps * 1000))
                }

                // Options go on the socket directly so stream IDs and passphrases
                // with special characters don't need URL escaping.
                try await conn.setSocketOption(SRTSocketOption(name: .latency, value: s.latencyMs))
                try await conn.setSocketOption(SRTSocketOption(name: .conntimeo, value: 5000))
                if !s.streamId.isEmpty {
                    try await conn.setSocketOption(SRTSocketOption(name: .streamid, value: s.streamId))
                }
                if !s.passphrase.isEmpty {
                    try await conn.setSocketOption(SRTSocketOption(name: .passphrase, value: s.passphrase))
                }
                let host = s.host.contains(":") ? "[\(s.host)]" : s.host
                guard let url = URL(string: "srt://\(host):\(s.port)") else {
                    throw SRTConnection.Error.unsupportedUri(nil)
                }

                await mixer.addOutput(st)
                connection = conn
                stream = st
                try await conn.connect(url)
                try Task.checkCancellation()
                await st.publish()
                retryCount = 0
                liveSince = Date()
                state = .live
                startWatchdog(conn)
            } catch is CancellationError {
                return
            } catch {
                connectionProblem(Self.describe(error))
            }
        }
    }

    /// SRT has no "disconnected" callback here, so watch the bytes actually sent.
    private func startWatchdog(_ conn: SRTConnection) {
        watchdog?.cancel()
        watchdog = Task {
            var lastBytes: UInt64 = 0
            var stalled = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                if Task.isCancelled { return }
                guard let perf = await conn.performanceData else {
                    stalled += 1
                    if stalled >= 5 { connectionProblem("Connection lost"); return }
                    continue
                }
                let bytes = perf.byteSentTotal
                let delta = bytes >= lastBytes ? bytes - lastBytes : 0
                lastBytes = bytes
                stalled = delta == 0 ? stalled + 1 : 0
                let mbps = Double(delta) * 8 / 1_000_000
                stats = String(format: "%.2f Mbps · lost %d · resent %d", mbps, perf.pktSndLossTotal, perf.pktRetransTotal)
                let isConnected = await conn.connected
                if stalled >= 5 || !isConnected {
                    connectionProblem("Connection lost")
                    return
                }
            }
        }
    }

    private func connectionProblem(_ reason: String) {
        guard wantLive else { return }
        if case .retrying = state { return }
        watchdog?.cancel()
        guard settings.reconnect else {
            stop()
            errorMessage = "Stream stopped: \(reason)"
            return
        }
        retryCount += 1
        let wait = min(10, 1 << min(retryCount, 4)) // 2, 4, 8, 10, 10… seconds
        connectTask?.cancel()
        connectTask = Task {
            await teardown()
            for left in stride(from: wait, to: 0, by: -1) {
                state = .retrying(seconds: left, reason: reason)
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                if Task.isCancelled { return }
            }
            if wantLive {
                state = .connecting
                connect()
            }
        }
    }

    private func teardown() async {
        watchdog?.cancel()
        watchdog = nil
        if let st = stream {
            await mixer.removeOutput(st)
            await st.close()
        }
        await connection?.close()
        stream = nil
        connection = nil
    }

    private static func describe(_ error: Error) -> String {
        if let e = error as? SRTConnection.Error {
            switch e {
            case .failedToConnect(let reason): return "Connection rejected (\(reason))"
            case .unsupportedUri: return "Invalid host"
            case .invalidState: return "Couldn't connect"
            }
        }
        return error.localizedDescription
    }
}
