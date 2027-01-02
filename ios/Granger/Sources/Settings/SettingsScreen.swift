import SwiftUI

/// Settings (Android's, for what I2 has): appearance, text size, Wikipedia language, Local only, history, About.
struct SettingsScreen: View {
    @Environment(AppSettings.self) private var settings
    @Environment(RecentStore.self) private var recent
    @Environment(\.dismiss) private var dismiss
    @Environment(\.core) private var core
    @Environment(LibraryModel.self) private var library
    /// The app language row is read again on coming back from the system Settings (Plan I8 F12).
    @Environment(\.scenePhase) private var scenePhase
    @State private var clearedRead = false
    @State private var tellUpdates = true
    @State private var clearedSearches = false
    @State private var savedBytes: Int64 = 0
    @State private var confirmClear = false
    @Environment(\.voice) private var voice
    @Environment(\.palette) private var palette
    @Environment(CrashLog.self) private var crashes
    @State private var showFeedback = false

    /// Android's summary: what the email is, and how many crash reports are kept.
    private var feedbackSummary: String {
        crashes.count == 0 ? L("An email from your mail app; you see what's included first")
            : L("An email from your mail app · \(crashes.count) crash reports kept on this phone")
    }

    /// The voice that reads, or "Read aloud" (Android's Voice row summary).
    private var voiceSummary: String {
        guard let installed = voice?.voice.installed.voices.value, !installed.isEmpty else { return L("Read aloud") }
        let chosen = voice?.voice.prefs.voiceId.value
        return (installed.first { $0.id.encode() == chosen?.encode() } ?? installed.first)?.title ?? L("Read aloud")
    }

    var body: some View {
        @Bindable var settings = settings
        Form {
            Section("Appearance") {
                Picker("Theme", selection: $settings.appearance) {
                    Text("Follow the phone").tag(Appearance.system)
                    Text("Field (light)").tag(Appearance.field)
                    Text("Night (dark)").tag(Appearance.night)
                }
                .pickerForTextSize()
                VStack(alignment: .leading) {
                    Text("Text size")
                    Slider(value: $settings.textScale, in: 0.8...2.0, step: 0.1)
                        .accessibilityValue("\(Int((settings.textScale * 100).rounded())) percent")
                }
                // Settings › Appearance › Language (Android's row; Plan I7 call 2): the app language, then the library's.
                NavigationLink {
                    LanguageSettingsScreen()
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        LabeledContent("Language", value: AppLanguage.name(AppLanguage.chosen))
                        // iOS's choice differs from the words on screen until Granger starts again (Plan I8 F12).
                        if scenePhase == .active, AppLanguage.restartNeeded { RestartLine() }
                    }
                }
                .accessibilityIdentifier("settings-language")
            }
            Section {
                Toggle("Local only", isOn: $settings.localOnly)
            } footer: {
                Text("Behave exactly as with no signal: show only what this phone holds.")
            }
            Section {
                Picker("Offline pictures", selection: $settings.savePictures) {
                    Text("Save pictures").tag(true)
                    Text("Text only (smaller)").tag(false)
                }
                .pickerForTextSize()
            } footer: {
                Text("Whether what you keep, and what's saved for now, carries its pictures.")
            }
            Section {
                Picker("Saved for now", selection: $settings.savedCapMb) {
                    ForEach(AppSettings.capChoices, id: \.self) { Text("\($0) MB").tag($0) }
                }
                .pickerForTextSize()
                .onChange(of: settings.savedCapMb) { core?.library.trimSaved(); refreshSaved() }
                Button("Clear saved for now", role: .destructive) { confirmClear = true }
                    .disabled(savedBytes == 0)
                    .accessibilityIdentifier("clear-saved")
            } footer: {
                Text("What you read online, kept so it opens again without the internet. The oldest goes first past the limit. \(savedBytes / 1_048_576) of \(settings.savedCapMb) MB used.")
            }
            .confirmationDialog("Clear saved for now?", isPresented: $confirmClear, titleVisibility: .visible) {
                Button("Clear", role: .destructive) { core?.library.clearSaved(); refreshSaved() }
            } message: {
                Text("What you read online goes from this phone. What you kept stays.")
            }
            Section {
                NavigationLink {
                    VoiceSettingsScreen()
                } label: {
                    LabeledContent("Voice", value: voiceSummary)
                }
                .accessibilityIdentifier("settings-voice")
                NavigationLink {
                    MediaSettingsScreen()
                } label: {
                    LabeledContent("Music & audiobooks", value: L("Folders on this phone, and the player"))
                }
                .accessibilityIdentifier("settings-media")
            }
            Section {
                // Models (Android's row, Plan I7 call 6): the embedder search by meaning uses, and the voices.
                NavigationLink {
                    SourceScreen(scope: .models, domain: nil, family: nil, bookSet: nil)
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Models")
                        Text("AI models for this phone").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    }
                }
                .accessibilityIdentifier("settings-models")
            }
            Section("Downloads") {
                Toggle("Download on Wi-Fi only", isOn: $settings.wifiOnly)
                    .onChange(of: settings.wifiOnly) { _, on in
                        Task { try? await core?.library.downloads.setWifiOnly(wifiOnly: on) }
                    }
                Toggle(isOn: $tellUpdates) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Tell me about updates")
                        Text("A notification, at most once a week").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    }
                }
                .accessibilityIdentifier("settings-updates")
                .onAppear { tellUpdates = core?.library.updatePrefs.tell ?? true }
                .onChange(of: tellUpdates) { _, on in
                    guard let prefs = core?.library.updatePrefs, prefs.tell != on else { return }
                    prefs.tell = on
                    if on { Task { await UpdateNotifications.ask() } } else { UpdateNotifications.cancel() }
                }
            }
            Section {
                Toggle("Keep adult topics out of suggestions", isOn: $settings.keepAdultOff)
            } header: {
                Text("Explore")
            } footer: {
                Text("Explore, Home, Timeline and games leave out sexual topics and explicit pictures. Search and the articles you open aren't affected.")
            }
            Section("History") {
                Button("Clear what you've read", role: .destructive) {
                    recent.clear()
                    // Plan LB2: pack pages are in the library database's History.
                    Task { try? await core?.library.clearRead() }
                    clearedRead = true
                }
                    // Pack pages read aren't in `recent`, so the button stays live until it's used (LB2 leftover).
                    .disabled(clearedRead)
                Button(clearedSearches ? "Recent searches cleared" : "Clear recent searches", role: .destructive) {
                    // Recent searches live in the library database, as Android's (Plan I7 Task 7c).
                    Task { try? await core?.library.clearRecentSearches() }
                    clearedSearches = true
                }
                .disabled(clearedSearches)
            }
            Section("About") {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Granger").font(Spectral.semibold(22))
                    Text("Your door to knowledge. Always open.").font(Spectral.italic(16))
                    Text("Knowledge is for all who seek it.").font(.footnote).foregroundStyle(.secondary)
                }
                LabeledContent("Version", value: Core.version)
                #if FRIENDS
                // The testers' extras (Plan I8 call 7): which build this is, by its version.
                Text(BuildExtras.kind == .debug ? L("Debug build \(ThisPhone.facts.versionName)") : L("Friends build \(ThisPhone.facts.versionName)"))
                    .font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    .accessibilityIdentifier("settings-friends-build")
                #endif
                Link("GPLv3 · source on GitHub", destination: URL(string: "https://github.com/nealt9000/Granger")!)
                // What's installed with its source and licence, then the bundled libraries (GRA-206).
                NavigationLink("Sources and licences") { CreditsScreen() }
                    .accessibilityIdentifier("settings-credits")
                #if FRIENDS
                // The Device check (Plan I8 call 5): what a tester's iPhone can measure by itself, for Send feedback.
                NavigationLink {
                    DeviceCheckScreen()
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Device check")
                        Text("Measures this iPhone for a tester's report").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    }
                }
                .accessibilityIdentifier("settings-device-check")
                #endif
                Text("© AETHERBOUND LLC").font(.footnote).foregroundStyle(.secondary)
            }
            Section {
                // Send feedback (Plan I7 call 3): Android's sheet, then Mail's compose sheet or the share sheet.
                Button { showFeedback = true } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Send feedback").foregroundStyle(palette.onSurface)
                        Text(feedbackSummary).font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    }
                }
                .accessibilityIdentifier("settings-feedback")
            }
        }
        .task(id: library.version) { refreshSaved() }
        .sheet(isPresented: $showFeedback) { NavigationStack { FeedbackSheet(log: crashes) } }
        .navigationTitle("Settings")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
    }

    private func refreshSaved() { savedBytes = core?.library.savedBytes() ?? 0 }
}

/// A menu picker's value is cut in the middle at the accessibility sizes ("Follow…phone"): there the choices open on
/// a page of their own instead, each on its own line.
private struct PickerForTextSize: ViewModifier {
    @Environment(\.dynamicTypeSize) private var size
    func body(content: Content) -> some View {
        if size.isAccessibilitySize { content.pickerStyle(.navigationLink) } else { content }
    }
}

extension View {
    func pickerForTextSize() -> some View { modifier(PickerForTextSize()) }
}
