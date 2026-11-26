import SwiftUI
import Shared

struct PredictionBar: View {
    let result: Shared.PredictionResult
    let onWordSelected: (String) -> Void
    let onLetterSelected: (String) -> Void
    let fontSizeScale: Double
    // When true, the bar always occupies its full height even with no
    // predictions so surrounding layout doesn't jump as results arrive/clear.
    var alwaysReserveSpace: Bool = false

    @Environment(\.isPowerSavingMode) private var isPowerSavingMode
    private let blurStyle: UIBlurEffect.Style = .systemChromeMaterial

    private var displayedWords: [String] {
        Array(result.words.prefix(3))
    }

    private var hasSymbols: Bool {
        displayedWords.contains { result.wordSymbols[$0] != nil }
    }

    private var barHeight: CGFloat {
        hasSymbols ? 60 : 44
    }

    private var isEmpty: Bool {
        result.words.isEmpty && result.letters.isEmpty
    }

    var body: some View {
        if !alwaysReserveSpace && isEmpty {
            EmptyView()
        } else {
            VStack(spacing: 0) {
                Divider()

                // Background with blur effect (replaced by solid OLED black in Low Power Mode)
                ZStack {
                    if PowerSavingPolicy.shared.allowTranslucentMaterials(powerSaving: isPowerSavingMode) {
                        VisualEffectView(effect: UIBlurEffect(style: blurStyle))
                            .ignoresSafeArea()
                    } else {
                        Color.black
                            .ignoresSafeArea()
                    }

                    HStack(spacing: 0) {
                        if !displayedWords.isEmpty {
                            ForEach(Array(displayedWords.enumerated()), id: \.element) { index, word in
                                if index > 0 {
                                    Divider()
                                        .padding(.vertical, 8)
                                }

                                Button(action: { onWordSelected(word) }) {
                                    VStack(spacing: 2) {
                                        if let symbolUrl = result.wordSymbols[word] {
                                            PredictionSymbolThumbnail(urlString: symbolUrl)
                                        }
                                        Text(word)
                                            .font(.system(size: (hasSymbols ? 14 : 17) * fontSizeScale))
                                            .lineLimit(1)
                                    }
                                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                                    .contentShape(Rectangle())
                                }
                                .foregroundStyle(Color.primary)
                            }
                        } else if !result.letters.isEmpty {
                            let letters = result.letters.map { String(describing: $0) }
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 12) {
                                    ForEach(letters, id: \.self) { letter in
                                        Button(action: { onLetterSelected(letter) }) {
                                            Text(letter)
                                                .font(.system(size: 20 * fontSizeScale, weight: .medium))
                                                .frame(minWidth: 32, minHeight: 32)
                                                .background(Color(.secondarySystemFill))
                                                .clipShape(RoundedRectangle(cornerRadius: 6))
                                        }
                                        .foregroundStyle(Color.primary)
                                    }
                                }
                                .padding(.horizontal, 8)
                            }
                        }
                    }
                }
                .frame(height: barHeight)
            }
        }
    }
}

private struct PredictionSymbolThumbnail: View {
    let urlString: String

    var body: some View {
        if let localImage = loadLocalImage() {
            Image(uiImage: localImage)
                .resizable()
                .scaledToFit()
                .frame(width: 24, height: 24)
        } else if let url = URL(string: urlString), url.scheme == "http" || url.scheme == "https" {
            AsyncImage(url: url) { image in
                image.resizable().scaledToFit()
            } placeholder: {
                Color.clear
            }
            .frame(width: 24, height: 24)
        }
    }

    private func loadLocalImage() -> UIImage? {
        if urlString.hasPrefix("file://"), let url = URL(string: urlString) {
            return UIImage(contentsOfFile: url.path)
        }
        if urlString.hasPrefix("/") {
            return UIImage(contentsOfFile: urlString)
        }
        return nil
    }
}

// Helper for UIVisualEffectView
struct VisualEffectView: UIViewRepresentable {
    var effect: UIVisualEffect?

    func makeUIView(context: Context) -> UIVisualEffectView {
        UIVisualEffectView(effect: effect)
    }

    func updateUIView(_ uiView: UIVisualEffectView, context: Context) {
        uiView.effect = effect
    }
}
