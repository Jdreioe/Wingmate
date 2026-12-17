#include "WindowsVoices.h"

#include <QJsonObject>
#include <QDeadlineTimer>
#include <QMap>
#include <QThread>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Foundation.Collections.h>
#include <winrt/Windows.Media.SpeechSynthesis.h>
#include <winrt/Windows.Storage.Streams.h>

namespace {
using namespace winrt::Windows::Media::SpeechSynthesis;

struct Apartment {
    Apartment() { winrt::init_apartment(); }
    ~Apartment() { winrt::uninit_apartment(); }
};

QString stringOf(const winrt::hstring& value) {
    return QString::fromWCharArray(value.c_str());
}

// WinRT cancellation is cooperative. Never wait for a cancelled operation to complete.
template<typename Operation>
auto result(const Operation& operation, const std::function<bool()>& cancelled) {
    using winrt::Windows::Foundation::AsyncStatus;
    QDeadlineTimer deadline(30000);
    while (operation.Status() == AsyncStatus::Started) {
        if (cancelled() || deadline.hasExpired()) {
            operation.Cancel();
            return decltype(operation.GetResults())(nullptr);
        }
        QThread::msleep(10);
    }
    return operation.GetResults();
}
}

QJsonArray WindowsVoices::installed() {
    QJsonArray voices;
    try {
        Apartment apartment;
        QMultiMap<QString, QJsonObject> sorted;
        for (const auto& voice : SpeechSynthesizer::AllVoices()) {
            const auto language = stringOf(voice.Language());
            const auto label = language + " — " + stringOf(voice.DisplayName());
            sorted.insert(label, {{"name", "windows:" + stringOf(voice.Id())}, {"language", language}, {"displayName", label}});
        }
        for (const auto& voice : sorted) voices.append(voice);
    } catch (const winrt::hresult_error&) {
        // OS diagnostics can contain user input.
    }
    return voices;
}

QByteArray WindowsVoices::synthesize(const QString& text, const QString& id, const QString& language,
                                     double rate, double pitch, const std::function<bool()>& cancelled) {
    try {
        Apartment apartment;
        SpeechSynthesizer synth;
        VoiceInformation selected{nullptr};
        // Cloud fallback can carry a provider's voice ID. Match its language locally.
        const bool pinned = id.startsWith("windows:");
        for (const auto& voice : SpeechSynthesizer::AllVoices()) {
            if (id == "windows:" + stringOf(voice.Id()) ||
                (!pinned && language.compare(stringOf(voice.Language()), Qt::CaseInsensitive) == 0)) {
                selected = voice;
                break;
            }
        }
        if (selected) synth.Voice(selected);
        else if (pinned) return {};
        synth.Options().SpeakingRate(qBound(0.5, rate, 6.0));
        synth.Options().AudioPitch(qBound(0.0, pitch, 2.0));
        auto stream = result(synth.SynthesizeTextToStreamAsync(winrt::hstring(text.toStdWString())), cancelled);
        if (!stream || cancelled() || stream.Size() == 0 || stream.Size() > INT_MAX) return {};
        using namespace winrt::Windows::Storage::Streams;
        const auto size = static_cast<uint32_t>(stream.Size());
        auto buffer = result(stream.ReadAsync(Buffer(size), size, InputStreamOptions::None), cancelled);
        if (!buffer || buffer.Length() != size) return {};
        return QByteArray(reinterpret_cast<const char*>(buffer.data()), size);
    } catch (const winrt::hresult_error&) {
        return {};
    }
}
