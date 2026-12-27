import GrangerCore
import SwiftUI

/// Settings › About › Sources and licences (GRA-206): what's installed with where it came from and on what terms, then
/// the third-party software (`LicencesScreen`). The list is shared with Android (`installedCredits`).
struct CreditsScreen: View {
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @State private var groups: [CreditGroup]?

    var body: some View {
        List {
            if let groups {
                if groups.isEmpty { Text("Nothing downloaded yet.") }
                ForEach(groups, id: \.section) { group in
                    Section(title(group.section)) {
                        ForEach(group.items, id: \.id) { row($0) }
                    }
                }
            }
            Section {
                NavigationLink {
                    LicencesScreen()
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Third-party software")
                        Text("The open-source libraries and fonts in Granger").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    }
                }
                .accessibilityIdentifier("settings-licences")
            }
        }
        .scrollContentBackground(.hidden)
        .background(palette.background)
        .navigationTitle("Sources and licences")
        .navigationBarTitleDisplayMode(.inline)
        .task { groups = core?.library.credits() ?? [] }
    }

    private func title(_ section: CreditSection) -> LocalizedStringKey {
        switch section {
        case .packs: "Packs"
        case .books: "Books"
        case .models: "Models"
        case .voices: "Voices"
        }
    }

    private func row(_ item: CreditItem) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(verbatim: item.title).foregroundStyle(palette.onSurface)
            Group {
                if let source = item.source { Text("From \(source)") } else { Text("Source not in Granger's catalog") }
                if !item.credit.isEmpty { Text(verbatim: item.credit) }
                if item.licence.isEmpty { Text("Licence not stated") } else { Text("Licence: \(item.licence)") }
            }
            .font(.footnote).foregroundStyle(palette.onSurfaceVariant)
            if let address = item.licenceUrl, let url = URL(string: address) {
                Link("Read the licence", destination: url).font(.footnote)
            }
        }
        // A row with a link must not make the whole cell the link.
        .buttonStyle(.borderless)
        .accessibilityElement(children: .contain)
    }
}
