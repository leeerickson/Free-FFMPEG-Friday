# SRT Camera (Android)

Stream your phone's front or rear camera, with the microphone, to any SRT ingest point: a server, a hardware decoder, vMix, OBS, or the desktop **SRT Streamer** app's receivers.

## Install
1. Download **SRT-Camera-Android** from the latest run of the *SRT Camera (Android)* workflow on GitHub Actions and unzip it.
2. Copy `SRT-Camera.apk` to the phone and open it. Android will ask you to allow installing apps from that source.
3. Allow camera access. Microphone access is optional; without it the stream is video only.

Requires Android 7.0 or newer.

## Use
1. Tap ⚙ and enter the destination: host or IP, port, and optionally a stream ID, a passphrase (10–79 characters) and the latency. You can also paste a whole `srt://host:port?streamid=…&passphrase=…` URL and the fields fill themselves in.
2. Choose resolution (360p to 4K), frame rate, bitrate, codec (H.264, or H.265 if your receiver supports it) and landscape or portrait.
3. Tap **GO LIVE**. The badge shows LIVE with a timer, plus the bitrate and lost packets.

While live you can switch between front and rear cameras, mute the microphone and pinch to zoom.

- **Adaptive bitrate** lowers the video bitrate when the network struggles and raises it again when it recovers.
- **Reconnect automatically** retries after 2, 4, 8 and then every 10 seconds if the connection drops.

The phone is the SRT **caller**, so the receiver must be listening (`mode=listener`). Quick test on a computer:

```bash
ffplay "srt://0.0.0.0:9000?mode=listener"
```

Then point the app at that computer's IP and port 9000.

Android stops camera access in the background, so the stream stops when you leave the app. The screen stays on while you're live.

## Build
GitHub Actions builds it (`.github/workflows/android.yml`). A second job boots an Android emulator, streams its camera to an FFmpeg SRT listener and checks that H.264 video and AAC audio arrive.

To build locally you need JDK 21 and the Android SDK with platform 37:

```bash
cd mobile/android
./gradlew assembleRelease
```

Release builds are signed with the debug key unless `ANDROID_KEYSTORE_FILE`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` are set.

An iPhone version is in [`mobile/ios`](../ios/README.md).

Built with [StreamPack](https://github.com/ThibaultBee/StreamPack) (Apache-2.0).
