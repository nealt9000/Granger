import Foundation

/// Plan I6 Task 9: every UI test starts from clean app data. Each test's `setUp` takes a new token and every launch in
/// that test passes it as `-resetData`; the app clears its data when the token is new to it (`DebugReset`), so a relaunch
/// inside one test keeps what the test's first launch left, and a failed test leaves nothing for the next.
enum CleanData {
    nonisolated(unsafe) private(set) static var token = UUID().uuidString

    static func renew() { token = UUID().uuidString }

    /// Plan LB F4b: the first read aloud's voice offer is answered already, so it doesn't cover a test that reads aloud;
    /// Plan G24's no-Spanish-voice note too.
    static var args: [String] { argsWithOffers + ["-gx.offered.map", "YES", "-gx.offered.medicine", "YES", "-gx.offered.dictionary", "YES"] }

    /// Plan GX: as [args], with the one-time offers of the map, WikiMed and Wiktionary still to make (their own tests).
    static var argsWithOffers: [String] { ["-resetData", token, "-lb.voiceOffered", "YES", "-g24.noVoiceNoted", "YES"] }
}
