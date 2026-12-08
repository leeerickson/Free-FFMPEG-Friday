import SwiftUI

struct SettingsView: View {
    @Binding var settings: StreamSettings
    let onSave: (StreamSettings) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var draft = StreamSettings()
    @State private var pastedURL = ""
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("srt://host:port?streamid=…", text: $pastedURL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                        .onChange(of: pastedURL) { text in
                            var d = draft
                            if d.apply(srtURL: text) { draft = d }
                        }
                } header: {
                    Text("Paste an SRT URL (optional)")
                } footer: {
                    Text("Fills in the fields below.")
                }

                Section("SRT destination") {
                    field("Host or IP", text: $draft.host, keyboard: .URL)
                    numberField("Port", value: $draft.port)
                    field("Stream ID (optional)", text: $draft.streamId)
                    SecureField("Passphrase (optional, 10–79 characters)", text: $draft.passphrase)
                        .textInputAutocapitalization(.never)
                    numberField("Latency (ms)", value: $draft.latencyMs)
                }

                Section {
                    Picker("Resolution", selection: $draft.resolution) {
                        ForEach(StreamSettings.Resolution.allCases) { Text($0.label).tag($0) }
                    }
                    Picker("Frame rate", selection: $draft.fps) {
                        ForEach(StreamSettings.frameRates, id: \.self) { Text("\($0) fps").tag($0) }
                    }
                    numberField("Video bitrate (kbps)", value: $draft.videoKbps)
                    Picker("Codec", selection: $draft.codec) {
                        ForEach(StreamSettings.Codec.allCases) { Text($0.rawValue).tag($0) }
                    }
                    Picker("Orientation", selection: $draft.orientation) {
                        ForEach(StreamSettings.Orientation.allCases) { Text($0.rawValue).tag($0) }
                    }
                    Toggle("Adaptive bitrate", isOn: $draft.adaptive)
                } header: {
                    Text("Video")
                } footer: {
                    Text("Adaptive bitrate lowers quality when the network struggles. Landscape streams are sent the right way up when the phone is held sideways with the camera on the left.")
                }

                Section {
                    numberField("Audio bitrate (kbps)", value: $draft.audioKbps)
                    Toggle("Reconnect automatically", isOn: $draft.reconnect)
                } header: {
                    Text("Audio and connection")
                } footer: {
                    Text("Latency: about 120 ms on a local network, 500–2000 ms over the internet or mobile data.")
                }
            }
            .navigationTitle("Stream settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        draft.host = draft.host.trimmingCharacters(in: .whitespaces)
                        draft.streamId = draft.streamId.trimmingCharacters(in: .whitespaces)
                        if let e = draft.validationError() {
                            error = e
                        } else {
                            onSave(draft)
                            dismiss()
                        }
                    }
                }
            }
            .alert("Check the settings", isPresented: Binding(
                get: { error != nil }, set: { if !$0 { error = nil } }
            )) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(error ?? "")
            }
        }
        .onAppear { draft = settings }
    }

    private func field(_ title: String, text: Binding<String>, keyboard: UIKeyboardType = .default) -> some View {
        TextField(title, text: text)
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .keyboardType(keyboard)
    }

    private func numberField(_ title: String, value: Binding<Int>) -> some View {
        HStack {
            Text(title)
            Spacer()
            TextField(title, value: value, format: .number.grouping(.never))
                .keyboardType(.numberPad)
                .multilineTextAlignment(.trailing)
                .frame(maxWidth: 120)
        }
    }
}
