#pragma once

#include <QJsonArray>
#include <QString>
#include <functional>

namespace WindowsVoices {
QJsonArray installed();
QByteArray synthesize(const QString& text, const QString& id, const QString& language,
                      double rate, double pitch, const std::function<bool()>& cancelled);
}
