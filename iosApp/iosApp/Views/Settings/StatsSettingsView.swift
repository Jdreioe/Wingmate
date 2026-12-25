import Charts
import Shared
import SwiftUI
import UniformTypeIdentifiers

/// How Messages go from first input to speech. Everything shown here is stored on this device;
/// the export is the only way out and goes where the Communicator chooses.
struct StatsSettingsView: View {
    @ObservedObject var settings: AppSettingsModel
    @StateObject private var model = MessageStatsModel()
    @State private var confirmTextRemoval = false
    @State private var confirmDeletion = false
    @State private var chooseExport = false
    @State private var exportDocument: StatsExportDocument?

    var body: some View {
        Form {
            if let enabled = model.enabled {
                recordingSection(enabled: enabled)
            }
            if let notice = model.notice {
                Section { Text(noticeKey(notice)).foregroundStyle(notice == .exported ? Color.primary : Color.red) }
            }
            if let report = model.report {
                Section {
                    Picker("stats.period", selection: Binding(
                        get: { model.dayCount },
                        set: { days in Task { await model.selectPeriod(days) } }
                    )) {
                        ForEach([7, 30, 90], id: \.self) { days in
                            Text(String(format: NSLocalizedString("stats.period.days", comment: ""), days)).tag(days)
                        }
                    }
                    .pickerStyle(.segmented)
                    if report.sessions.isEmpty {
                        Text("stats.empty").foregroundStyle(.secondary)
                    }
                }
                if !report.sessions.isEmpty {
                    StatsReportSections(report: report)
                }
                Section {
                    Button("stats.export") { chooseExport = true }
                        .confirmationDialog("stats.export", isPresented: $chooseExport, titleVisibility: .visible) {
                            Button("stats.export.without_text") { export(includeText: false) }
                            Button("stats.export.with_text") { export(includeText: true) }
                            Button("common.cancel", role: .cancel) {}
                        } message: {
                            Text("stats.export.footer")
                        }
                    Button("stats.delete", role: .destructive) { confirmDeletion = true }
                        .confirmationDialog("stats.delete.title", isPresented: $confirmDeletion, titleVisibility: .visible) {
                            Button("common.delete", role: .destructive) { Task { await model.deleteAll() } }
                            Button("common.cancel", role: .cancel) {}
                        } message: {
                            Text("stats.delete.message")
                        }
                } footer: {
                    Text("stats.export.footer")
                }
            }
            // The separate Open Board Logging record for clinicians; Stats neither read nor delete it.
            Section {
                Toggle("settings.accessibility.usage_logging", isOn: Binding(
                    get: { settings.usageLoggingEnabled },
                    set: { settings.setUsageLoggingEnabled($0) }
                ))
            } header: {
                Text("stats.logging")
            } footer: {
                Text("stats.logging.footer")
            }
        }
        .navigationTitle(Text("stats.title"))
        .navigationBarTitleDisplayMode(.inline)
        .task {
            // Left behind if the app was closed while the save sheet was open.
            if exportDocument == nil { model.removeTemporaryExports() }
            await model.refresh()
        }
        .onChange(of: exportDocument == nil) { _, closed in
            if closed { model.removeTemporaryExports() }
        }
        .fileExporter(
            isPresented: Binding(get: { exportDocument != nil }, set: { if !$0 { exportDocument = nil } }),
            document: exportDocument,
            contentType: .json,
            defaultFilename: MessageStatsModel.exportFilename()
        ) { result in
            if case .success = result { model.notice = .exported } else { model.notice = .exportFailed }
        }
    }

    private func recordingSection(enabled: Bool) -> some View {
        Section {
            Toggle("stats.enable", isOn: Binding(
                get: { enabled },
                set: { value in Task { await model.setEnabled(value) } }
            ))
            Toggle("stats.text", isOn: Binding(
                get: { model.includeText },
                set: { value in
                    if value { Task { await model.setIncludeText(true) } } else { confirmTextRemoval = true }
                }
            ))
            .confirmationDialog("stats.text.remove.title", isPresented: $confirmTextRemoval, titleVisibility: .visible) {
                Button("stats.text.remove.action", role: .destructive) { Task { await model.setIncludeText(false) } }
                Button("common.cancel", role: .cancel) {}
            } message: {
                Text("stats.text.remove.message")
            }
        } footer: {
            Text("stats.enable.footer")
        }
    }

    private func noticeKey(_ notice: MessageStatsModel.Notice) -> LocalizedStringKey {
        switch notice {
        case .failed: "stats.failed"
        case .exported: "stats.exported"
        case .exportFailed: "stats.export.failed"
        }
    }

    private func export(includeText: Bool) {
        Task {
            if let json = await model.export(includeText: includeText) {
                exportDocument = StatsExportDocument(json: json)
            }
        }
    }
}

private struct StatsExportDocument: FileDocument {
    static let readableContentTypes: [UTType] = [.json]
    let json: String

    init(json: String) { self.json = json }

    init(configuration: ReadConfiguration) throws {
        json = String(decoding: configuration.file.regularFileContents ?? Data(), as: UTF8.self)
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: Data(json.utf8))
    }
}

private struct StatsReportSections: View {
    let report: Shared.MessageStatsReport

    /// A very long session shows its end; the export has all of it.
    private static let maxSessions = 10
    private static let maxSessionMessages = 50

    private var summary: Shared.MessageStatsSummary { report.summary }

    var body: some View {
        Section {
            HStack(alignment: .top, spacing: 16) {
                StatsTile(label: "stats.spoken", value: Int(summary.spoken).formatted())
                StatsTile(label: "stats.deleted", value: summary.recordedDeletions.map { $0.intValue.formatted() })
            }
            HStack(alignment: .top, spacing: 16) {
                StatsTile(label: "stats.restarted", value: summary.recordedRestarts.map { $0.intValue.formatted() })
                StatsTile(
                    label: "stats.deleted_share",
                    value: summary.deletedWordsPercent.map { ($0.doubleValue / 100).formatted(.percent) }
                )
            }
            StatsMessagesChart(days: report.days)
        } header: {
            Text("stats.messages")
        } footer: {
            if summary.spokenFromHistory > 0 {
                Text(String(
                    format: NSLocalizedString("stats.history.note", comment: ""),
                    Int(summary.spokenFromHistory).formatted()
                ))
            }
        }
        Section("stats.time") {
            HStack(alignment: .top, spacing: 16) {
                StatsTile(label: "stats.time.label", value: summary.medianComposeMillis.map { durationText($0.int64Value) })
                StatsTile(label: "stats.finished.label", value: summary.medianFinishedMillis.map { durationText($0.int64Value) })
            }
            StatsLineChart(
                days: report.days,
                label: "stats.time.label",
                value: { $0.medianComposeMillis.map { $0.doubleValue / 1000 } },
                format: { durationText(Int64($0 * 1000)) }
            )
        }
        Section("stats.speed") {
            HStack(alignment: .top, spacing: 16) {
                StatsTile(label: "stats.speed.label", value: summary.wordsPerMinute.map { oneDecimal($0.doubleValue) })
                StatsTile(label: "stats.words.label", value: summary.averageWords.map { oneDecimal($0.doubleValue) })
            }
            StatsLineChart(
                days: report.days,
                label: "stats.speed.label",
                value: { $0.wordsPerMinute?.doubleValue },
                format: oneDecimal
            )
        }
        Section("stats.sessions") {
            ForEach(Array(report.sessions.prefix(Self.maxSessions).enumerated()), id: \.element.startedAt) { index, session in
                StatsSessionRow(session: session, messageLimit: Self.maxSessionMessages, open: index == 0)
            }
        }
    }
}

private struct StatsTile: View {
    let label: LocalizedStringKey
    let value: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value ?? "–").font(.title2.weight(.semibold))
            Text(label).font(.caption).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// A colour-blind-safe pair, stepped separately for light and dark cards.
private enum StatsColor {
    static let spoken = dynamic(light: 0x257DE0, dark: 0x338CED)
    static let deleted = dynamic(light: 0xF47230, dark: 0xE76624)

    private static func dynamic(light: Int, dark: Int) -> Color {
        Color(uiColor: UIColor { traits in
            let hex = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(
                red: CGFloat(hex >> 16 & 0xFF) / 255,
                green: CGFloat(hex >> 8 & 0xFF) / 255,
                blue: CGFloat(hex & 0xFF) / 255,
                alpha: 1
            )
        })
    }
}

private extension Shared.MessageStatsDay {
    /// Noon in the local calendar, so a clock change never moves it to another day.
    var date: Date {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = .gmt
        var parts = utc.dateComponents([.year, .month, .day], from: Date(timeIntervalSince1970: Double(epochDay) * 86_400))
        parts.hour = 12
        return Calendar(identifier: .gregorian).date(from: parts) ?? .now
    }
}

private func day(on date: Date?, in days: [Shared.MessageStatsDay], fallback: (Shared.MessageStatsDay) -> Bool) -> Shared.MessageStatsDay? {
    if let date, let picked = days.first(where: { Calendar.current.isDate($0.date, inSameDayAs: date) }) { return picked }
    return days.last(where: fallback)
}

private struct StatsMessagesChart: View {
    let days: [Shared.MessageStatsDay]
    @State private var selection: Date?

    var body: some View {
        let spoken = NSLocalizedString("stats.spoken", comment: "")
        let deleted = NSLocalizedString("stats.deleted", comment: "")
        VStack(alignment: .leading, spacing: 8) {
            if let day = day(on: selection, in: days, fallback: { $0.summary.spoken + $0.summary.deleted > 0 }) {
                HStack(spacing: 12) {
                    Text(day.date, format: .dateTime.day().month().year()).foregroundStyle(.secondary)
                    legend(spoken, Int(day.summary.spoken).formatted(), StatsColor.spoken)
                    legend(deleted, day.summary.recordedDeletions.map { $0.intValue.formatted() } ?? "–", StatsColor.deleted)
                }
                .font(.caption)
            }
            Chart {
                ForEach(days, id: \.epochDay) { day in
                    BarMark(x: .value("", day.date, unit: .day), y: .value(spoken, day.summary.spoken))
                        .foregroundStyle(by: .value("", spoken))
                    BarMark(x: .value("", day.date, unit: .day), y: .value(deleted, day.summary.deleted))
                        .foregroundStyle(by: .value("", deleted))
                }
            }
            .chartForegroundStyleScale([spoken: StatsColor.spoken, deleted: StatsColor.deleted])
            .chartLegend(.hidden)
            .chartXSelection(value: $selection)
            .frame(height: 170)
        }
        .padding(.vertical, 4)
    }

    private func legend(_ label: String, _ count: String, _ color: Color) -> some View {
        HStack(spacing: 6) {
            Circle().fill(color).frame(width: 8, height: 8)
            Text(verbatim: "\(label) \(count)")
        }
    }
}

/// Days without a measurement get no dot instead of a zero.
private struct StatsLineChart: View {
    let days: [Shared.MessageStatsDay]
    let label: String
    let value: (Shared.MessageStatsSummary) -> Double?
    let format: (Double) -> String
    @State private var selection: Date?

    var body: some View {
        let name = NSLocalizedString(label, comment: "")
        let measured = days.filter { value($0.summary) != nil }
        if let first = days.first, let last = days.last, !measured.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                if let day = day(on: selection, in: days, fallback: { value($0.summary) != nil }) {
                    HStack(spacing: 12) {
                        Text(day.date, format: .dateTime.day().month().year()).foregroundStyle(.secondary)
                        Text(value(day.summary).map(format) ?? "–")
                    }
                    .font(.caption)
                }
                Chart(measured, id: \.epochDay) { day in
                    let amount = value(day.summary) ?? 0
                    LineMark(x: .value("", day.date, unit: .day), y: .value(name, amount))
                        .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                    PointMark(x: .value("", day.date, unit: .day), y: .value(name, amount))
                        .symbolSize(64)
                        .accessibilityValue(format(amount))
                }
                .foregroundStyle(StatsColor.spoken)
                .chartXScale(domain: Calendar.current.startOfDay(for: first.date)...last.date.addingTimeInterval(43_200))
                .chartYScale(domain: .automatic(includesZero: true))
                .chartYAxis {
                    AxisMarks(values: .automatic(desiredCount: 3)) { mark in
                        AxisGridLine()
                        AxisValueLabel { if let amount = mark.as(Double.self) { Text(format(amount)) } }
                    }
                }
                .chartXSelection(value: $selection)
                .frame(height: 170)
            }
            .padding(.vertical, 4)
        }
    }
}

private struct StatsSessionRow: View {
    let session: Shared.MessageStatsSession
    let messageLimit: Int
    @State var open: Bool

    var body: some View {
        DisclosureGroup(isExpanded: $open) {
            ForEach(Array(session.events.suffix(messageLimit).reversed().enumerated()), id: \.offset) { _, event in
                VStack(alignment: .leading, spacing: 2) {
                    Text(messageText(event))
                    Text(outcomeText(event)).font(.caption).foregroundStyle(.secondary)
                }
            }
        } label: {
            VStack(alignment: .leading, spacing: 2) {
                Text(date(session.startedAt)..<date(max(session.endedAt, session.startedAt + 1)), format: .interval.day().month(.abbreviated).hour().minute())
                Text(sessionCount)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var sessionCount: String {
        let count = session.events.count
        let format = count == 1
            ? NSLocalizedString("stats.session.one", comment: "")
            : NSLocalizedString("stats.session.other", comment: "")
        return String(format: format, count)
    }

    private func messageText(_ event: Shared.MessageStatsEvent) -> String {
        if let text = event.text { return text.trimmingCharacters(in: .whitespacesAndNewlines) }
        let format = event.words == 1
            ? NSLocalizedString("stats.words.one", comment: "")
            : NSLocalizedString("stats.words.other", comment: "")
        return String(format: format, Int(event.words))
    }

    private func date(_ millis: Int64) -> Date { Date(timeIntervalSince1970: Double(millis) / 1000) }

    private func outcomeText(_ event: Shared.MessageStatsEvent) -> String {
        let duration = event.composeMillis.map { durationText($0.int64Value) }
        if event.repeated { return NSLocalizedString("stats.event.repeated", comment: "") }
        if event.fromHistory { return NSLocalizedString("stats.event.from_history", comment: "") }
        switch event.outcome {
        case .deleted:
            return duration.map { String(format: NSLocalizedString("stats.event.deleted_after", comment: ""), $0) }
                ?? NSLocalizedString("stats.deleted", comment: "")
        case .spokeninparts:
            return NSLocalizedString("stats.event.spoken_in_parts", comment: "")
        default:
            return duration.map { String(format: NSLocalizedString("stats.event.spoken_after", comment: ""), $0) }
                ?? NSLocalizedString("stats.spoken", comment: "")
        }
    }
}

private func oneDecimal(_ value: Double) -> String {
    value.formatted(.number.precision(.fractionLength(0...1)))
}

private func durationText(_ millis: Int64) -> String {
    let duration = Duration.seconds((Double(millis) / 1000).rounded())
    return duration.formatted(.units(allowed: [.hours, .minutes, .seconds], width: .narrow, maximumUnitCount: 2))
}
