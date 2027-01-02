import GrangerCore
import SwiftUI

/// A room's or whole subject's "Keep this room" (Plan O2 Task 6, Android's KeepRoomRow): a sheet of the packs that hold
/// it (nothing ticked), then its best-known articles; while those are kept it says how far it has got, with Cancel.
struct KeepRoomRow: View {
    let subjectId: String
    let facetId: String?
    let name: String
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @State private var offer: RoomOffer?
    @State private var progress: KeepProgress?
    @State private var open = false

    private var key: String { "\(subjectId).\(facetId ?? "*")" }

    var body: some View {
        Group {
            if let progress, progress.running {
                HStack(spacing: 12) {
                    Text(L("Keeping · \(Int(progress.done)) of \(Int(progress.total))")).accessibilityIdentifier("keep-room-progress")
                    Button("Cancel") { core?.library.cancelRoom(roomKey: key); self.progress = nil }
                }
            } else if let offer, !offer.articles.isEmpty || offer.pack != nil || offer.share != nil {
                Button("Keep this room") { open = true }.buttonStyle(.bordered).accessibilityIdentifier("keep-room")
            } else {
                // Something must be here for the tasks below to run: SwiftUI gives an empty Group none.
                Color.clear.frame(height: 0)
            }
        }
        // Asked again when the sheet closes or a keep ends: what was got since isn't offered again.
        .task(id: "\(key)|\(open)|\(progress == nil)") {
            if !open, let core { offer = try? await core.library.roomOffer(subjectId: subjectId, facetId: facetId) }
        }
        .task(id: key) {
            while !Task.isCancelled {
                progress = core?.library.roomProgress(roomKey: key)
                try? await Task.sleep(for: .seconds(1))
            }
        }
        .sheet(isPresented: $open) {
            if let offer {
                KeepRoomSheet(offer: offer, name: name) {
                    core?.library.keepRoom(roomKey: key, offer: offer)
                    progress = core?.library.roomProgress(roomKey: key)
                }
                .halfSheet([.medium, .large])
            }
        }
    }
}

private struct KeepRoomSheet: View {
    let offer: RoomOffer
    let name: String
    let keep: () -> Void
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(\.dismiss) private var dismiss
    @State private var chosen: Set<String> = []

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text(L("Keep \(name) on this phone")).font(.headline).padding(.horizontal, 16).padding(.vertical, 12)
                if let pack = offer.pack {
                    row(L("\(pack.title) · \(size(pack.sizeBytes))"), L("A whole pack on this subject, every article in it."), id: "keep-room-pack") {
                        get([pack.id])
                    }
                }
                if let share = offer.share { packs(share) }
                if !offer.articles.isEmpty {
                    row(L("Its \(offer.articles.count) best-known articles · about \(size(offer.estimateBytes))"),
                        L("Kept one by one in the background, with their pictures unless Offline pictures is Text only."), id: "keep-room-articles") {
                        keep()
                        dismiss()
                    }
                } else if offer.onPhone > 0 {
                    // Said, not left out without a word (GRA-241).
                    note(L("The \(Int(offer.onPhone)) best-known articles here are already on this phone."))
                        .accessibilityIdentifier("keep-room-on-phone")
                }
            }
            .padding(.bottom, 24)
        }
        .background(palette.background)
    }

    @ViewBuilder private func packs(_ share: RoomShare) -> some View {
        if share.have > 0 { note(L("You have about \(Int(share.have))% of this room")) }
        if share.generalFirst {
            note(L("No subject pack covers much of this room."))
            group(L("One big pack instead"), share.general)
            group(L("Packs on this subject"), share.subject)
        } else {
            group(L("Packs on this subject"), share.subject)
            group(L("One big pack instead"), share.general)
        }
        group(L("Also on this subject"), share.also)
        let bytes = share.sizeOf(chosen: chosen)
        if bytes > 0 {
            // The hand-picked packs have no share to add.
            if (share.subject + share.general).contains(where: { chosen.contains($0.id) }) {
                note(L("Together: about \(Int(share.together(chosen: chosen)))% of this room · \(size(bytes))"))
            }
            let free = core?.library.freeBytes() ?? Int64.max
            if bytes > free { note(L("Not enough space: \(size(free)) free.")) }
            Button(L("Get · \(size(bytes))")) { get(Array(chosen)) }
                .buttonStyle(.borderedProminent).disabled(bytes > free)
                .padding(.horizontal, 16).accessibilityIdentifier("keep-room-get")
        }
    }

    @ViewBuilder private func group(_ title: String, _ list: [RoomPack]) -> some View {
        if !list.isEmpty {
            Text(title).font(.subheadline.weight(.semibold)).accessibilityAddTraits(.isHeader).padding(.horizontal, 16).padding(.top, 12)
            ForEach(list, id: \.id) { pack in
                let ticked = chosen.contains(pack.id)
                Button { if ticked { chosen.remove(pack.id) } else { chosen.insert(pack.id) } } label: {
                    HStack(spacing: 12) {
                        Image(systemName: ticked ? "checkmark.square.fill" : "square").font(.title3)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L("\(pack.title) · \(size(pack.sizeBytes))")).foregroundStyle(palette.onSurface)
                            if let percent = pack.percent?.intValue {
                                Text(percent >= 100 ? L("Every article in this room") : L("About \(percent)% of this room"))
                                    .font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                            }
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 48).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(ticked ? .isSelected : [])
                .accessibilityIdentifier("keep-room-choice")
            }
        }
    }

    private func row(_ title: String, _ summary: String, id: String, _ tap: @escaping () -> Void) -> some View {
        Button(action: tap) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).foregroundStyle(palette.onSurface)
                Text(summary).font(.footnote).foregroundStyle(palette.onSurfaceVariant)
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .padding(.horizontal, 16).padding(.vertical, 8).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(id)
    }

    private func note(_ text: String) -> some View {
        Text(text).font(.footnote).foregroundStyle(palette.onSurfaceVariant).padding(.horizontal, 16).padding(.vertical, 8)
    }

    private func size(_ bytes: Int64) -> String { ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file) }

    private func get(_ ids: [String]) {
        let library = core?.library
        Task { for id in ids { _ = try? await library?.getPack(id: id) } }
        dismiss()
    }
}
