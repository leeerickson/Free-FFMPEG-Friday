@preconcurrency import AVFoundation
import CoreMedia
import CoreVideo
import HaishinKit
import UIKit

/// A moving colour-bar pattern with a 1 kHz tone, used instead of the camera
/// when the app runs with `-testSignal` (the iOS Simulator has no camera).
@MainActor
final class TestSignal {
    private var task: Task<Void, Never>?
    private var pool: CVPixelBufferPool?
    private let width = 1280
    private let height = 720
    private let fps: Int32 = 30

    func start(mixer: MediaMixer) {
        let attrs: [String: Any] = [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
            kCVPixelBufferCGBitmapContextCompatibilityKey as String: true,
            kCVPixelBufferIOSurfacePropertiesKey as String: [:],
        ]
        CVPixelBufferPoolCreate(nil, nil, attrs as CFDictionary, &pool)
        guard let format = AVAudioFormat(standardFormatWithSampleRate: 48_000, channels: 2) else { return }
        let samplesPerFrame = AVAudioFrameCount(48_000 / Int(fps))
        let startTime = CMClockGetTime(CMClockGetHostTimeClock())
        let clock = ContinuousClock()
        let start = clock.now
        task = Task { [weak self] in
            var frame: Int64 = 0
            while !Task.isCancelled {
                guard let self else { return }
                let time = startTime + CMTime(value: frame, timescale: self.fps)
                if let video = self.makeVideo(frame: frame, time: time) {
                    await mixer.append(video)
                }
                if let audio = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: samplesPerFrame),
                   let ch = audio.floatChannelData {
                    audio.frameLength = samplesPerFrame
                    for i in 0..<Int(samplesPerFrame) {
                        let t = Double(frame * Int64(samplesPerFrame) + Int64(i)) / 48_000
                        let v = Float(sin(2 * .pi * 1000 * t) * 0.1)
                        ch[0][i] = v
                        ch[1][i] = v
                    }
                    await mixer.append(audio, when: AVAudioTime(
                        hostTime: AVAudioTime.hostTime(forSeconds: time.seconds),
                        sampleTime: frame * Int64(samplesPerFrame), atRate: 48_000))
                }
                frame += 1
                let next = start.advanced(by: .nanoseconds(frame * 1_000_000_000 / Int64(self.fps)))
                try? await clock.sleep(until: next)
            }
        }
    }

    func stop() {
        task?.cancel()
        task = nil
    }

    private func makeVideo(frame: Int64, time: CMTime) -> CMSampleBuffer? {
        guard let pool else { return nil }
        var pb: CVPixelBuffer?
        guard CVPixelBufferPoolCreatePixelBuffer(nil, pool, &pb) == kCVReturnSuccess, let pb else { return nil }
        CVPixelBufferLockBaseAddress(pb, [])
        if let ctx = CGContext(
            data: CVPixelBufferGetBaseAddress(pb), width: width, height: height, bitsPerComponent: 8,
            bytesPerRow: CVPixelBufferGetBytesPerRow(pb), space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue) {
            let colors: [UIColor] = [.white, .yellow, .cyan, .green, .magenta, .red, .blue]
            let bar = CGFloat(width) / CGFloat(colors.count)
            for (i, c) in colors.enumerated() {
                ctx.setFillColor(c.cgColor)
                ctx.fill(CGRect(x: CGFloat(i) * bar, y: 0, width: bar + 1, height: CGFloat(height)))
            }
            // A black square that moves, so frames visibly differ.
            let x = CGFloat(frame % 120) / 120 * CGFloat(width - 120)
            ctx.setFillColor(UIColor.black.cgColor)
            ctx.fill(CGRect(x: x, y: CGFloat(height) / 2 - 60, width: 120, height: 120))
        }
        CVPixelBufferUnlockBaseAddress(pb, [])
        var desc: CMVideoFormatDescription?
        guard CMVideoFormatDescriptionCreateForImageBuffer(
            allocator: kCFAllocatorDefault, imageBuffer: pb, formatDescriptionOut: &desc) == noErr,
              let desc else { return nil }
        var timing = CMSampleTimingInfo(
            duration: CMTime(value: 1, timescale: fps), presentationTimeStamp: time, decodeTimeStamp: .invalid)
        var sample: CMSampleBuffer?
        CMSampleBufferCreateReadyWithImageBuffer(
            allocator: kCFAllocatorDefault, imageBuffer: pb, formatDescription: desc,
            sampleTiming: &timing, sampleBufferOut: &sample)
        return sample
    }
}
