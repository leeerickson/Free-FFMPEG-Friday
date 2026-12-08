import Foundation

/// Everything the user can change, saved in UserDefaults.
struct StreamSettings: Codable, Equatable {
    var host = ""
    var port = 9000
    var streamId = ""
    var passphrase = ""
    var latencyMs = 500

    var resolution = Resolution.p720
    var fps = 30
    var videoKbps = 4000
    var codec = Codec.h264
    var orientation = Orientation.landscape
    var adaptive = true

    var audioKbps = 128
    var reconnect = true
    var useFrontCamera = false

    enum Resolution: String, Codable, CaseIterable, Identifiable {
        case p360 = "640x360", p480 = "854x480", p720 = "1280x720", p1080 = "1920x1080", p2160 = "3840x2160"
        var id: String { rawValue }
        var width: Int { Int(rawValue.split(separator: "x")[0])! }
        var height: Int { Int(rawValue.split(separator: "x")[1])! }
        var label: String {
            switch self {
            case .p360: return "360p (640×360)"
            case .p480: return "480p (854×480)"
            case .p720: return "720p (1280×720)"
            case .p1080: return "1080p (1920×1080)"
            case .p2160: return "4K (3840×2160)"
            }
        }
    }

    enum Codec: String, Codable, CaseIterable, Identifiable {
        case h264 = "H.264", hevc = "H.265 / HEVC"
        var id: String { rawValue }
    }

    enum Orientation: String, Codable, CaseIterable, Identifiable {
        case landscape = "Landscape", portrait = "Portrait (vertical video)"
        var id: String { rawValue }
    }

    static let frameRates = [24, 25, 30, 50, 60]

    /// srt://host:port with the passphrase hidden, for the on-screen label.
    var destinationLabel: String {
        if host.isEmpty { return "No destination yet. Tap ⚙ to add one." }
        var s = "srt://\(host):\(port)"
        if !streamId.isEmpty { s += " · id \(streamId)" }
        if !passphrase.isEmpty { s += " · encrypted" }
        return s
    }

    var videoSummary: String {
        let codecName = codec == .hevc ? "H.265" : "H.264"
        let o = orientation == .portrait ? " · portrait" : ""
        return "\(resolution.rawValue) \(fps)fps \(codecName) \(videoKbps) kbps\(o)"
    }

    /// Returns a message for the first invalid field, or nil when everything is fine.
    func validationError() -> String? {
        let h = host.trimmingCharacters(in: .whitespaces)
        if h.isEmpty || h.contains(" ") || h.contains("://") {
            return "Enter a host name or IP address, for example 192.168.1.20."
        }
        if !(1...65535).contains(port) { return "The port must be between 1 and 65535." }
        if !passphrase.isEmpty && !(10...79).contains(passphrase.count) {
            return "SRT passphrases are 10–79 characters."
        }
        if !(20...8000).contains(latencyMs) { return "Latency must be 20–8000 ms." }
        if !(200...50_000).contains(videoKbps) { return "Video bitrate must be 200–50000 kbps." }
        if !(32...320).contains(audioKbps) { return "Audio bitrate must be 32–320 kbps." }
        return nil
    }

    // MARK: storage

    private static let key = "stream_settings"

    static func load() -> StreamSettings {
        guard let data = UserDefaults.standard.data(forKey: key),
              let s = try? JSONDecoder().decode(StreamSettings.self, from: data) else {
            return StreamSettings()
        }
        return s
    }

    func save() {
        if let data = try? JSONEncoder().encode(self) {
            UserDefaults.standard.set(data, forKey: Self.key)
        }
    }

    /// Fills fields from an srt:// URL such as srt://host:9000?streamid=x&passphrase=y&latency=200.
    mutating func apply(srtURL text: String) -> Bool {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard t.lowercased().hasPrefix("srt://"),
              let comps = URLComponents(string: t), let h = comps.host, !h.isEmpty else { return false }
        host = h
        if let p = comps.port, (1...65535).contains(p) { port = p }
        for item in comps.queryItems ?? [] {
            guard let v = item.value else { continue }
            switch item.name {
            case "streamid": streamId = v
            case "passphrase": passphrase = v
            case "latency":
                // FFmpeg URLs give latency in microseconds, srt-live-transmit in milliseconds.
                if let n = Int(v) { latencyMs = n > 20_000 ? n / 1000 : n }
            default: break
            }
        }
        return true
    }
}
