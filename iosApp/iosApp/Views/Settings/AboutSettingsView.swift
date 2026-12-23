import SwiftUI

struct AboutSettingsView: View {
    private var version: String {
        let info = Bundle.main.infoDictionary
        let short = info?["CFBundleShortVersionString"] as? String ?? "—"
        let build = info?["CFBundleVersion"] as? String ?? "—"
        return "\(Self.releaseName(short)) (\(build))"
    }

    /// Releases are named after their date, v23-12-2026, but Apple only accepts 2026.12.23.
    static func releaseName(_ version: String) -> String {
        let parts = version.split(separator: ".").compactMap { Int($0) }
        guard parts.count == 3, parts[0] >= 2026 else { return version }
        return String(format: "v%02d-%02d-%04d", parts[2], parts[1], parts[0])
    }

    var body: some View {
        Form {
            Section {
                LabeledContent("about.version", value: version)
                    .textSelection(.enabled)
                Link("about.privacy_policy", destination: WingmateLinks.privacyPolicy)
            }

            Section {
                Link("about.help", destination: WingmateLinks.support)
                LabeledContent("about.email", value: WingmateLinks.supportEmail)
                    .textSelection(.enabled)
            } header: {
                Text("about.support")
            }

            Section {
                Text("about.credits.developer")
                Text("about.credits.logo")
                Text("about.credits.symbols")
                Link("ARASAAC", destination: WingmateLinks.arasaac)
                Link("OpenSymbols", destination: WingmateLinks.openSymbols)
            } header: {
                Text("about.credits")
            }

            Section {
                Link("about.source", destination: WingmateLinks.sourceCode)
            } footer: {
                Text("about.license")
            }
        }
        .navigationTitle(Text("settings.category.about"))
        .navigationBarTitleDisplayMode(.inline)
    }
}
