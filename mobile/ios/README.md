# SRT Camera (iPhone and iPad)

Stream your iPhone's front or rear camera, with the microphone, to any SRT ingest point. It has the same features as the [Android app](../android/README.md).

## Install
GitHub Actions builds an **unsigned** IPA: download **SRT-Camera-iOS-unsigned-ipa** from the latest run of the *SRT Camera (iOS)* workflow and unzip it. iPhones only run signed apps, so you sign it yourself in one of these ways:

- **Sideloadly or AltStore** (free, Windows or Mac): install `SRT-Camera-unsigned.ipa` with your Apple ID. With a free Apple ID the app works for 7 days, then you install it again.
- **Your own Apple Developer account** ($99/year): sign the IPA, or build from source in Xcode, and it lasts a year. TestFlight or the App Store also need this account.
- **Xcode on a Mac** (free): build from source (below) and run it on your phone with a free Apple ID. This also lasts 7 days.

Requires iOS 16 or newer.

## Use
1. Tap ⚙ and enter the destination: host or IP, port, and optionally a stream ID, a passphrase (10–79 characters) and the latency. You can also paste a whole `srt://host:port?streamid=…&passphrase=…` URL.
2. Choose resolution (360p to 4K), frame rate, bitrate, codec (H.264 or H.265) and landscape or portrait.
3. Tap **GO LIVE**. The badge shows LIVE with a timer, plus the bitrate, lost and resent packets.

While live you can switch cameras and mute the microphone. **Adaptive bitrate** lowers quality when the network struggles. **Reconnect automatically** retries after 2, 4, 8 and then every 10 seconds.

The phone is the SRT **caller**, so the receiver must be listening (`mode=listener`). For a receiver on your local network, allow **Local Network** access when iOS asks. The stream stops if you leave the app, and the screen stays on while you're live.

## Build
CI (`.github/workflows/ios.yml`) generates the Xcode project with [XcodeGen](https://github.com/yonaskolb/XcodeGen) and builds the IPA. It then runs the app in the iOS Simulator with a generated test pattern, since the Simulator has no camera, and checks that H.264 video and AAC audio arrive at an SRT listener.

On a Mac with Xcode 26 or newer:

```bash
brew install xcodegen
```

```bash
cd mobile/ios && xcodegen generate && open SRTCamera.xcodeproj
```

Then pick your team under Signing & Capabilities and run.

Built with [HaishinKit](https://github.com/HaishinKit/HaishinKit.swift) (BSD-3-Clause).
