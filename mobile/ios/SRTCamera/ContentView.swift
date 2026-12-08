@preconcurrency import AVFoundation
import HaishinKit
import SwiftUI

private let accent = Color(red: 0.23, green: 0.51, blue: 0.96)
private let liveRed = Color(red: 0.94, green: 0.27, blue: 0.27)
private let warn = Color(red: 0.96, green: 0.62, blue: 0.04)

/// Hosts HaishinKit's Metal preview view.
struct PreviewView: UIViewRepresentable {
    let view: MTHKView
    func makeUIView(context: Context) -> MTHKView { view }
    func updateUIView(_ uiView: MTHKView, context: Context) {}
}

struct ContentView: View {
    @StateObject private var streamer = Streamer()
    @State private var settings = StreamSettings.load()
    @State private var showSettings = false
    @State private var cameraDenied = false

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            PreviewView(view: streamer.preview).ignoresSafeArea()

            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 6) {
                        statusPill
                        Text(infoText)
                            .font(.system(size: 12, design: .monospaced))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 12).padding(.vertical, 6)
                            .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 14))
                    }
                    Spacer()
                    roundButton("gearshape.fill", label: "Settings") {
                        if streamer.isActive {
                            streamer.errorMessage = "Stop streaming to change settings."
                        } else {
                            showSettings = true
                        }
                    }
                    .opacity(streamer.isActive ? 0.4 : 1)
                }
                Spacer()
                HStack(spacing: 28) {
                    roundButton(streamer.micMuted ? "mic.slash.fill" : "mic.fill",
                                label: streamer.micMuted ? "Unmute microphone" : "Mute microphone",
                                tint: streamer.micMuted ? liveRed : .white) {
                        streamer.toggleMic()
                    }
                    liveButton
                    roundButton("arrow.triangle.2.circlepath.camera.fill", label: "Switch camera") {
                        streamer.switchCamera()
                    }
                }
                .frame(maxWidth: .infinity)
            }
            .padding(16)
        }
        .sheet(isPresented: $showSettings) {
            SettingsView(settings: $settings) { saved in
                settings = saved
                saved.save()
                streamer.update(settings: saved)
            }
        }
        .alert("SRT Camera", isPresented: Binding(
            get: { streamer.errorMessage != nil },
            set: { if !$0 { streamer.errorMessage = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(streamer.errorMessage ?? "")
        }
        .alert("Camera access needed", isPresented: $cameraDenied) {
            Button("Open Settings") {
                if let url = URL(string: UIApplication.openSettingsURLString) {
                    UIApplication.shared.open(url)
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("SRT Camera needs the camera to stream. The microphone is optional.")
        }
        .task { await startUp() }
    }

    // MARK: pieces

    private var statusPill: some View {
        HStack(spacing: 8) {
            Circle().fill(statusColor).frame(width: 10, height: 10)
            TimelineView(.periodic(from: .now, by: 1)) { context in
                Text(statusText(now: context.date))
                    .font(.system(size: 14, weight: .semibold))
                    .monospacedDigit()
                    .foregroundStyle(.white)
            }
        }
        .padding(.horizontal, 12).padding(.vertical, 6)
        .background(.black.opacity(0.6), in: Capsule())
    }

    private var liveButton: some View {
        let active = streamer.isActive
        return Button {
            if active {
                streamer.stop()
            } else if settings.validationError() != nil {
                showSettings = true
            } else {
                streamer.goLive()
            }
        } label: {
            Text(active ? "STOP" : "GO LIVE")
                .font(.system(size: 18, weight: .black))
                .tracking(1.5)
                .foregroundStyle(active ? liveRed : .white)
                .frame(width: 160, height: 60)
                .background(active ? Color.white.opacity(0.9) : liveRed, in: Capsule())
        }
        .accessibilityLabel(active ? "Stop streaming" : "Go live")
    }

    private func roundButton(_ symbol: String, label: String, tint: Color = .white,
                             action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 20))
                .foregroundStyle(tint)
                .frame(width: 52, height: 52)
                .background(.black.opacity(0.6), in: Circle())
                .overlay(Circle().stroke(.white.opacity(0.2), lineWidth: 1))
        }
        .accessibilityLabel(label)
    }

    private var statusColor: Color {
        switch streamer.state {
        case .offline: return .gray
        case .connecting, .retrying: return warn
        case .live: return liveRed
        }
    }

    private func statusText(now: Date) -> String {
        switch streamer.state {
        case .offline: return "OFFLINE"
        case .connecting: return "CONNECTING…"
        case .retrying(let s, _): return "RETRY IN \(s)s"
        case .live:
            let secs = max(0, Int(now.timeIntervalSince(streamer.liveSince)))
            return String(format: "LIVE  %02d:%02d:%02d", secs / 3600, (secs / 60) % 60, secs % 60)
        }
    }

    private var infoText: String {
        switch streamer.state {
        case .live: return "\(settings.destinationLabel)\n\(streamer.stats)"
        case .retrying(_, let reason): return "\(reason)\n\(settings.destinationLabel)"
        default: return "\(settings.destinationLabel)\n\(settings.videoSummary)"
        }
    }

    // MARK: start-up

    private func startUp() async {
        applyTestArguments()
        if !Streamer.useTestSignal {
            let camera = await AVCaptureDevice.requestAccess(for: .video)
            _ = await AVCaptureDevice.requestAccess(for: .audio)
            if !camera {
                cameraDenied = true
                return
            }
        }
        streamer.start(with: settings)
        if settings.host.isEmpty {
            showSettings = true
        } else if UserDefaults.standard.bool(forKey: "autostart") {
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            streamer.goLive()
        }
    }

    /// CI test hook: `-testSignal YES -srtHost 127.0.0.1 -srtPort 9000 -autostart YES`.
    private func applyTestArguments() {
        let d = UserDefaults.standard
        if let host = d.string(forKey: "srtHost") {
            settings.host = host
            let port = d.integer(forKey: "srtPort")
            if port > 0 { settings.port = port }
            let latency = d.integer(forKey: "srtLatency")
            if latency > 0 { settings.latencyMs = latency }
            settings.save()
        }
    }
}
