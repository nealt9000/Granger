import SwiftUI

/// A reader with its bars hidden (a tap in the page, a page turn) keeps a way out (Plan I8 F11): a small Back button in
/// the top corner, which closes the reader, so the screen under it comes back with its bars and the tab bar. A tap in the
/// page still brings the bars back, as on Android.
private struct ChromeBack: ViewModifier {
    let hidden: Bool
    @Environment(\.dismiss) private var dismiss
    @Environment(\.palette) private var palette

    func body(content: Content) -> some View {
        content.overlay(alignment: .topLeading) {
            if hidden {
                Button { dismiss() } label: {
                    Image(systemName: "chevron.backward").font(.body.weight(.semibold))
                        .foregroundStyle(palette.onSurface)
                        .frame(width: 44, height: 44)
                        .background(.regularMaterial, in: Circle())
                }
                .buttonStyle(.plain)
                .padding(.leading, 12).padding(.top, 8)
                .accessibilityLabel("Back")
                .accessibilityIdentifier("chrome-back")
                .transition(.opacity)
            }
        }
    }
}

extension View {
    /// The Back button over a reader whose bars are hidden.
    func chromeBack(hidden: Bool) -> some View { modifier(ChromeBack(hidden: hidden)) }
}
