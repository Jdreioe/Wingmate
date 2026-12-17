#pragma once

#include <QJsonArray>
#include <atomic>
#include <functional>

namespace AudioExport {
enum class Result { Saved, Cancelled, Unsupported, SynthesisFailed, DecodeFailed, WriteFailed };
using Synthesize = std::function<QByteArray(const QJsonObject&)>;

Result save(const QString& path, const QJsonArray& parts, const Synthesize& synthesize,
            const std::atomic_bool& cancelled);
}
