import AVFoundation
import GrangerCoreKit
import XCTest
@testable import Granger

/// Plan I5 Task 8: the Owl through the core's Piper rules (IosPiperSpeech over Swift's sherpa-onnx engine) into the
/// AVAudioEngine output the shared ReadAloudEngine writes to. GRANGER_TEST_VOICE as the spike's; skipped without it.
final class VoiceTests: XCTestCase {
    func testTheOwlSpeaksThroughTheCoreIntoTheOutput() async throws {
        let dir = try SherpaSpikeTests.voiceDir()
        let id = VoiceIdGranger(dir: dir.lastPathComponent, speaker: 0)
        let voice = Voice(id: id, title: "Granger voice (Owl)", language: "en-GB", speakers: 1)
        let factory = IosPiperSpeech.Factory(voicesDirs: { [dir.deletingLastPathComponent().path] }, natives: PiperNativesImpl())
        let speech = try await factory.open(voice: voice)
        var chunks: [Pcm] = []
        for await pcm in speech.synthesize(text: "Mr. Darcy arrived at 10 a.m. on the 3rd.", speed: 1) { chunks.append(pcm) }
        XCTAssertEqual(chunks.count, 1, "one sentence, one piece")
        let pcm = try XCTUnwrap(chunks.first)
        XCTAssertEqual(pcm.sampleRate, 22050)
        XCTAssertGreaterThan(pcm.durationMs, 1500)

        let output = AvAudioSpeechOutput()
        output.open(sampleRate: pcm.sampleRate)
        output.play()
        let started = Date()
        try await output.write(pcm: pcm)
        // The write returns once all but the last fifth of a second is queued; the rest plays out.
        XCTAssertGreaterThan(Date().timeIntervalSince(started) * 1000, Double(pcm.durationMs) - 600, "the write waits for the audio")
        try await Task.sleep(for: .seconds(1))
        XCTAssertGreaterThan(output.playedMs, pcm.durationMs - 300, "the node played it back")
        output.flush()
        XCTAssertEqual(output.playedMs, 0)
        output.close()
        speech.close()
    }

    /// The system voices are listed as Android lists its engine's: English, each named with its language.
    func testSystemVoicesAreListed() {
        let titles = VoiceTitles(granger: "Granger voice (%1$s)", system: "System voice %1$s (%2$s)", systemDefault: "System voice default (%1$s)")
        let voices = IosSystemSpeech.shared.voices(titles: titles, english: true)
        for v in voices {
            XCTAssertTrue(v.language.hasPrefix("en"))
            XCTAssertTrue(v.title.hasPrefix("System voice "))
        }
    }

    /// Plan I8 F4a: no novelty voice (Albert) and no Personal Voice is offered, and the phone's default English voice leads.
    func testSystemVoicesLeaveOutNoveltyAndLeadWithTheDefault() {
        let titles = VoiceTitles(granger: "Granger voice (%1$s)", system: "System voice %1$s (%2$s)", systemDefault: "System voice default (%1$s)")
        let voices = IosSystemSpeech.shared.voices(titles: titles, english: true)
        let ids = voices.compactMap { ($0.id as? VoiceIdSystem)?.name }
        for id in ids {
            let traits = AVSpeechSynthesisVoice(identifier: id)?.voiceTraits ?? []
            XCTAssertFalse(traits.contains(.isNoveltyVoice), "a novelty voice offered: \(id)")
            XCTAssertFalse(traits.contains(.isPersonalVoice), "a personal voice offered: \(id)")
        }
        let novelty = AVSpeechSynthesisVoice.speechVoices().filter { $0.language.hasPrefix("en") && $0.voiceTraits.contains(.isNoveltyVoice) }
        if !novelty.isEmpty { XCTAssertFalse(ids.contains(novelty[0].identifier), "Albert and the like left out") }
        if let first = ids.first, let wanted = IosSystemSpeech.shared.defaultId(),
           AVSpeechSynthesisVoice(identifier: wanted)?.voiceTraits.contains(.isNoveltyVoice) == false {
            XCTAssertEqual(first, wanted, "the default English voice first")
        }
    }

    /// The order itself: English only, novelty (bit 0) and personal (bit 1) voices out, the default first, then quality.
    func testSystemVoiceOrder() {
        func v(_ id: String, _ lang: String = "en-US", quality: Int64 = 1, traits: Int64 = 0) -> IosSystemSpeech.Listed {
            IosSystemSpeech.Listed(id: id, name: id, language: lang, quality: quality, traits: traits)
        }
        let listed = [v("Albert", traits: 1), v("Mine", traits: 2), v("Ava", quality: 2), v("Samantha"), v("Zoe", quality: 3), v("Paulina", "es-MX")]
        XCTAssertEqual(IosSystemSpeech.shared.order(voices: listed, defaultId: "Samantha", english: true).map(\.id), ["Samantha", "Zoe", "Ava"])
        XCTAssertEqual(IosSystemSpeech.shared.order(voices: listed, defaultId: nil, english: true).map(\.id), ["Zoe", "Ava", "Samantha"])
        XCTAssertEqual(IosSystemSpeech.shared.order(voices: listed, defaultId: "Albert", english: true).map(\.id), ["Zoe", "Ava", "Samantha"])
    }

    /// Plan G24: the other languages' voices, for texts in them: premium and enhanced first, no novelty or personal voice.
    func testOtherLanguageVoicesForTextsInThem() {
        func v(_ id: String, _ lang: String, quality: Int64 = 1, traits: Int64 = 0) -> IosSystemSpeech.Listed {
            IosSystemSpeech.Listed(id: id, name: id, language: lang, quality: quality, traits: traits)
        }
        let listed = [v("Samantha", "en-US"), v("Paulina", "es-MX"), v("Monica", "es-ES", quality: 2), v("Jorge", "es-ES", quality: 3),
                      v("Bad News", "es-ES", traits: 1), v("Thomas", "fr-FR")]
        XCTAssertEqual(IosSystemSpeech.shared.order(voices: listed, defaultId: "Samantha", english: false).map(\.id), ["Jorge", "Monica", "Paulina", "Thomas"])
        // The core keeps them apart from the English list, and a Spanish text goes to the best Spanish one (injected list:
        // the Simulator may have none).
        let owl = Voice(id: VoiceIdGranger(dir: "vits-piper-en_GB-granger_owl-medium", speaker: 0), title: "Owl", language: "en-GB", speakers: 1)
        let jorge = Voice(id: VoiceIdSystem(engine: "com.apple.speech", name: "Jorge"), title: "Jorge", language: "es-ES", speakers: 1)
        let paulina = Voice(id: VoiceIdSystem(engine: "com.apple.speech", name: "Paulina"), title: "Paulina", language: "es-MX", speakers: 1)
        let pick = VoiceForText.shared.pick(chosen: owl, language: "es", voices: [owl, jorge, paulina], picked: paulina.id)
        XCTAssertEqual(pick?.voice.title, "Paulina")
        XCTAssertEqual(pick?.why, .phone)
        XCTAssertEqual(VoiceForText.shared.pick(chosen: owl, language: "en", voices: [owl, jorge], picked: nil)?.voice.title, "Owl")
    }
}

/// GRA-244: the mini player's way back to the page being read aloud.
final class SpokenPageTests: XCTestCase {
    func testTheSourceKeyGivesTheReader() {
        XCTAssertEqual(SpokenPage.route(sourceKey: "book:abc"), .book(id: "abc"))
        XCTAssertEqual(SpokenPage.route(sourceKey: "pack:survival/A/Water"), .packReader(pack: "survival", path: "A/Water", fragment: nil))
        XCTAssertNil(SpokenPage.route(sourceKey: "text:answer"))
    }

    func testThePageIsPushedOnceOnTheTabsStack() {
        let book = Route.book(id: "abc")
        XCTAssertEqual(SpokenPage.path([], opening: book), [book])
        XCTAssertEqual(SpokenPage.path([.games], opening: book), [.games, book])
        XCTAssertEqual(SpokenPage.path([.games, book, .downloads], opening: book), [.games, book])
        let passage = Route.bookAt(id: "abc", passage: BookPassage(href: "c.xhtml", quote: "q", before: ""))
        XCTAssertEqual(SpokenPage.path([passage], opening: book), [passage])
        let article = Route.packReader(pack: "p", path: "A/Water", fragment: nil)
        let atSection = Route.packReader(pack: "p", path: "A/Water", fragment: "boiling")
        XCTAssertEqual(SpokenPage.path([atSection], opening: article), [atSection])
    }
}
