import GrangerCoreKit
import SwiftUI

/// The reader's star (Android's reader bar): Saved lists what's starred.
struct SaveButton: View {
    let packId: String
    let path: String
    let title: String
    @Environment(\.core) private var core
    @State private var saved = false

    var body: some View {
        Button {
            let add = !saved
            Task { @MainActor in try? await core?.library.setSaved(packId: packId, path: path, title: title, saved: add) }
        } label: { Image(systemName: saved ? "star.fill" : "star") }
        .accessibilityLabel(saved ? L("Remove bookmark") : L("Add bookmark"))
        .accessibilityIdentifier("reader-save")
        .task(id: "\(packId)/\(path)") {
            guard let core else { return }
            for await now in core.library.isSaved(packId: packId, path: path) { saved = now.boolValue }
        }
    }
}
