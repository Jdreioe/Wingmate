#pragma once

#include <QJsonArray>
#include <QString>

class PdfExporter {
public:
    static bool exportScreenToPdf(const QString& screenName, const QJsonArray& pages, const QString& outputPath);
};
