import AVFoundation
import Foundation
import MediaPlayer

/// 图书馆 iOS 满血逐段听书控制器（1:1 复刻 Android `NovelTtsController.kt`）
/// - 逐段朗读 + 当前朗读段落高亮索引 + 自动滚屏跟随 + 点击任意段落跳播；
/// - 真正暂停/继续 + 上一段/下一段 + 语速/音调调节 + 系统中文音色选择（含 Siri/增强音色）；
/// - 睡眠定时（关闭 / 读完本章 / 15 / 30 / 60 分钟倒计时）+ 章末自动连播下一章；
/// - 正确处理来电打断、拔耳机自动暂停、锁屏媒体控制（`MPNowPlayingInfoCenter`）。
final class NovelTtsController: NSObject, ObservableObject, AVSpeechSynthesizerDelegate {
    @Published var isActive: Bool = false
    @Published var isPaused: Bool = false
    @Published var currentParagraphIndex: Int? = nil
    @Published var speechRate: Float = 0.50
    @Published var pitch: Float = 1.0
    @Published var selectedVoiceId: String = ""
    @Published var autoNextChapter: Bool = true
    @Published var sleepMinutesRemaining: Int = 0
    @Published var stopAfterCurrentChapter: Bool = false

    private let synthesizer = AVSpeechSynthesizer()
    private var paragraphs: [String] = []
    private var chapterTitle: String = ""
    private var bookTitle: String = ""
    private var onChapterFinished: (() -> Void)?
    private var sleepTimer: Timer?
    private var isManualInterrupt = false

    struct VoiceOption: Identifiable, Hashable {
        let id: String
        let name: String
        let qualityLabel: String
    }

    var availableChineseVoices: [VoiceOption] {
        let voices = AVSpeechSynthesisVoice.speechVoices().filter {
            $0.language.lowercased().hasPrefix("zh")
        }
        return voices.sorted { a, b in
            if a.quality.rawValue != b.quality.rawValue { return a.quality.rawValue > b.quality.rawValue }
            return a.name < b.name
        }.map { v in
            let q: String
            switch v.quality {
            case .premium: q = "超拟真"
            case .enhanced: q = "增强"
            default: q = "标准"
            }
            return VoiceOption(id: v.identifier, name: v.name, qualityLabel: q)
        }
    }

    override init() {
        super.init()
        synthesizer.delegate = self
        setupAudioNotifications()
        setupRemoteCommands()
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
        sleepTimer?.invalidate()
    }

    func applySettings(rate: Float, pitch: Float, voiceId: String, autoNext: Bool) {
        self.speechRate = min(0.70, max(0.32, rate))
        self.pitch = min(1.5, max(0.7, pitch))
        self.selectedVoiceId = voiceId
        self.autoNextChapter = autoNext
    }

    func startChapter(
        bookTitle: String,
        chapterTitle: String,
        paragraphs: [String],
        startIndex: Int = 0,
        onChapterFinished: @escaping () -> Void
    ) {
        self.bookTitle = bookTitle
        self.chapterTitle = chapterTitle
        self.paragraphs = paragraphs.filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        self.onChapterFinished = onChapterFinished
        guard !self.paragraphs.isEmpty else {
            stop()
            return
        }
        activateAudioSession()
        let safeStart = max(0, min(self.paragraphs.count - 1, startIndex))
        speakParagraph(at: safeStart)
    }

    func speakParagraph(at index: Int) {
        guard index >= 0 && index < paragraphs.count else {
            handleEndOfChapter()
            return
        }
        isManualInterrupt = true
        synthesizer.stopSpeaking(at: .immediate)
        isManualInterrupt = false

        currentParagraphIndex = index
        isActive = true
        isPaused = false

        let utterance = AVSpeechUtterance(string: paragraphs[index])
        if !selectedVoiceId.isEmpty, let v = AVSpeechSynthesisVoice(identifier: selectedVoiceId) {
            utterance.voice = v
        } else {
            utterance.voice = AVSpeechSynthesisVoice(language: "zh-CN")
        }
        utterance.rate = speechRate
        utterance.pitchMultiplier = pitch
        utterance.postUtteranceDelay = 0.16
        synthesizer.speak(utterance)
        updateNowPlayingInfo()
    }

    func togglePauseResume() {
        guard isActive else { return }
        if isPaused {
            if synthesizer.isPaused {
                synthesizer.continueSpeaking()
            } else if let idx = currentParagraphIndex {
                speakParagraph(at: idx)
            }
            isPaused = false
        } else {
            synthesizer.pauseSpeaking(at: .word)
            isPaused = true
        }
        updateNowPlayingInfo()
    }

    func previousParagraph() {
        guard let cur = currentParagraphIndex else { return }
        speakParagraph(at: max(0, cur - 1))
    }

    func nextParagraph() {
        guard let cur = currentParagraphIndex else { return }
        if cur + 1 < paragraphs.count {
            speakParagraph(at: cur + 1)
        } else {
            handleEndOfChapter()
        }
    }

    func setSleepTimer(minutes: Int, afterChapter: Bool = false) {
        sleepTimer?.invalidate()
        sleepTimer = nil
        stopAfterCurrentChapter = afterChapter
        sleepMinutesRemaining = max(0, minutes)
        guard minutes > 0 else { return }
        sleepTimer = Timer.scheduledTimer(withTimeInterval: 60, repeats: true) { [weak self] _ in
            guard let self else { return }
            DispatchQueue.main.async {
                if self.sleepMinutesRemaining <= 1 {
                    self.sleepMinutesRemaining = 0
                    self.stop()
                } else {
                    self.sleepMinutesRemaining -= 1
                }
            }
        }
    }

    func stop() {
        isManualInterrupt = true
        synthesizer.stopSpeaking(at: .immediate)
        isManualInterrupt = false
        sleepTimer?.invalidate()
        sleepTimer = nil
        sleepMinutesRemaining = 0
        stopAfterCurrentChapter = false
        isActive = false
        isPaused = false
        currentParagraphIndex = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }

    // MARK: - AVSpeechSynthesizerDelegate

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        DispatchQueue.main.async {
            guard !self.isManualInterrupt, self.isActive, !self.isPaused else { return }
            let nextIdx = (self.currentParagraphIndex ?? -1) + 1
            if nextIdx < self.paragraphs.count {
                self.speakParagraph(at: nextIdx)
            } else {
                self.handleEndOfChapter()
            }
        }
    }

    private func handleEndOfChapter() {
        if stopAfterCurrentChapter || !autoNextChapter {
            stop()
        } else {
            onChapterFinished?()
        }
    }

    // MARK: - 音频会话 / 打断监听 / 锁屏控制

    private func activateAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .spokenAudio, options: [.allowBluetooth, .allowAirPlay])
        try? session.setActive(true)
    }

    private func setupAudioNotifications() {
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleAudioInterruption(_:)),
            name: AVAudioSession.interruptionNotification,
            object: nil
        )
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleRouteChange(_:)),
            name: AVAudioSession.routeChangeNotification,
            object: nil
        )
    }

    @objc private func handleAudioInterruption(_ note: Notification) {
        guard let info = note.userInfo,
              let typeVal = info[AVAudioSessionInterruptionTypeKey] as? UInt,
              let type = AVAudioSession.InterruptionType(rawValue: typeVal) else { return }
        DispatchQueue.main.async {
            if type == .began && self.isActive && !self.isPaused {
                self.synthesizer.pauseSpeaking(at: .word)
                self.isPaused = true
            }
        }
    }

    @objc private func handleRouteChange(_ note: Notification) {
        guard let info = note.userInfo,
              let reasonVal = info[AVAudioSessionRouteChangeReasonKey] as? UInt,
              let reason = AVAudioSession.RouteChangeReason(rawValue: reasonVal) else { return }
        if reason == .oldDeviceUnavailable {
            DispatchQueue.main.async {
                if self.isActive && !self.isPaused {
                    self.synthesizer.pauseSpeaking(at: .word)
                    self.isPaused = true
                }
            }
        }
    }

    private func setupRemoteCommands() {
        let cmd = MPRemoteCommandCenter.shared()
        cmd.togglePlayPauseCommand.addTarget { [weak self] _ in
            guard let self, self.isActive else { return .noActionableNowPlayingItem }
            self.togglePauseResume()
            return .success
        }
        cmd.nextTrackCommand.addTarget { [weak self] _ in
            guard let self, self.isActive else { return .noActionableNowPlayingItem }
            self.nextParagraph()
            return .success
        }
        cmd.previousTrackCommand.addTarget { [weak self] _ in
            guard let self, self.isActive else { return .noActionableNowPlayingItem }
            self.previousParagraph()
            return .success
        }
    }

    private func updateNowPlayingInfo() {
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: chapterTitle.isEmpty ? bookTitle : chapterTitle,
            MPMediaItemPropertyArtist: bookTitle,
            MPNowPlayingInfoPropertyPlaybackRate: isPaused ? 0.0 : 1.0
        ]
        if let idx = currentParagraphIndex {
            info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = Double(idx)
            info[MPMediaItemPropertyPlaybackDuration] = Double(max(1, paragraphs.count))
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }
}
