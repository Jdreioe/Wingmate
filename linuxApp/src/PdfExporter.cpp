#include "PdfExporter.h"

#include <QColor>
#include <QFile>
#include <QFont>
#include <QGuiApplication>
#include <QImage>
#include <QJsonObject>
#include <QPageLayout>
#include <QPageSize>
#include <QPainter>
#include <QPrinter>
#include <QRectF>
#include <QUrl>

namespace {
QImage loadLocalPictogram(const QString& imageUrl) {
    if (imageUrl.isEmpty()) return {};
    QString localPath = imageUrl;
    if (imageUrl.startsWith(QStringLiteral("file://"))) {
        localPath = QUrl(imageUrl).toLocalFile();
    } else if (imageUrl.startsWith(QStringLiteral("http://")) || imageUrl.startsWith(QStringLiteral("https://"))) {
        return {};
    }
    if (!QFile::exists(localPath)) return {};
    QImage img(localPath);
    return img;
}
}

bool PdfExporter::exportScreenToPdf(const QString& screenName, const QJsonArray& pages, const QString& outputPath) {
    if (pages.isEmpty() || outputPath.isEmpty()) return false;

    QPrinter printer(QPrinter::HighResolution);
    printer.setOutputFormat(QPrinter::PdfFormat);
    printer.setOutputFileName(outputPath);
    printer.setPageOrientation(QPageLayout::Landscape);
    printer.setPageSize(QPageSize(QPageSize::A4));
    printer.setPageMargins(QMarginsF(12, 12, 12, 12), QPageLayout::Millimeter);

    QPainter painter;
    if (!painter.begin(&printer)) return false;

    const QString fontFamily = qGuiApp ? QGuiApplication::font().family() : QStringLiteral("sans-serif");
    const QRectF pageRect = printer.pageRect(QPrinter::DevicePixel);
    // Scale all layout geometry from typographic points (1/72 in) to printer device pixels (e.g. 1200 dpi)
    const qreal pt = qMax<qreal>(1.0, printer.resolution() / 72.0);

    for (int p = 0; p < pages.size(); ++p) {
        if (p > 0) printer.newPage();
        const QJsonObject page = pages[p].toObject();
        const QString title = page.value(QStringLiteral("title")).toString();
        const int rows = qMax(1, page.value(QStringLiteral("rows")).toInt(4));
        const int cols = qMax(1, page.value(QStringLiteral("columns")).toInt(4));
        const QJsonArray cells = page.value(QStringLiteral("cells")).toArray();

        // Header
        const qreal headerH = pageRect.height() * 0.07;
        QFont headerFont(fontFamily, 16, QFont::Bold);
        painter.setFont(headerFont);
        painter.setPen(QColor(QStringLiteral("#232629")));
        painter.drawText(
            QRectF(0, 0, pageRect.width(), headerH),
            Qt::AlignLeft | Qt::AlignVCenter,
            screenName + QStringLiteral(" — ") + title
        );

        const qreal headerGap = 8.0 * pt;
        const QRectF gridRect(0, headerH + headerGap, pageRect.width(), pageRect.height() - headerH - headerGap);
        const qreal gap = 6.0 * pt;
        const qreal borderWidth = 1.5 * pt;
        const qreal cornerRadius = 6.0 * pt;
        const qreal innerPad = 6.0 * pt;
        const qreal cellW = (gridRect.width() - gap * (cols - 1)) / cols;
        const qreal cellH = (gridRect.height() - gap * (rows - 1)) / rows;

        QFont cellFont(fontFamily, 12, QFont::DemiBold);
        painter.setFont(cellFont);

        for (const auto& cellVal : cells) {
            const QJsonObject c = cellVal.toObject();
            const int r = c.value(QStringLiteral("row")).toInt();
            const int col = c.value(QStringLiteral("column")).toInt();
            if (r < 0 || r >= rows || col < 0 || col >= cols) continue;
            const int rSpan = qBound(1, c.value(QStringLiteral("rowSpan")).toInt(1), rows - r);
            const int cSpan = qBound(1, c.value(QStringLiteral("columnSpan")).toInt(1), cols - col);
            const QString label = c.value(QStringLiteral("label")).toString();
            const QString bgHex = c.value(QStringLiteral("backgroundColor")).toString();
            const QString borderHex = c.value(QStringLiteral("borderColor")).toString();
            const QString imgUrl = c.value(QStringLiteral("imageUrl")).toString();
            const bool isLink = c.value(QStringLiteral("isLink")).toBool(false);

            const qreal x = gridRect.left() + col * (cellW + gap);
            const qreal y = gridRect.top() + r * (cellH + gap);
            const qreal w = cSpan * cellW + (cSpan - 1) * gap;
            const qreal h = rSpan * cellH + (rSpan - 1) * gap;
            const QRectF rect(x, y, w, h);

            QColor bg = QColor::isValidColorName(bgHex) ? QColor(bgHex) : QColor(isLink ? QStringLiteral("#d6ecfa") : QStringLiteral("#f5f7f9"));
            QColor border = QColor::isValidColorName(borderHex) ? QColor(borderHex) : QColor(isLink ? QStringLiteral("#2980b9") : QStringLiteral("#95a5a6"));

            painter.setBrush(bg);
            painter.setPen(QPen(border, borderWidth));
            painter.drawRoundedRect(rect, cornerRadius, cornerRadius);

            const QRectF inner = rect.adjusted(innerPad, innerPad, -innerPad, -innerPad);
            const QImage pic = loadLocalPictogram(imgUrl);
            const double lum = 0.299 * bg.redF() + 0.587 * bg.greenF() + 0.114 * bg.blueF();
            painter.setPen(lum < 0.5 ? QColor(QStringLiteral("#ffffff")) : QColor(QStringLiteral("#1b1e20")));
            if (!pic.isNull()) {
                const QRectF imgBox(inner.left(), inner.top(), inner.width(), inner.height() * 0.62);
                const QSizeF scaled = QSizeF(pic.size()).scaled(imgBox.size(), Qt::KeepAspectRatio);
                const QRectF dst(
                    imgBox.left() + (imgBox.width() - scaled.width()) / 2.0,
                    imgBox.top() + (imgBox.height() - scaled.height()) / 2.0,
                    scaled.width(),
                    scaled.height()
                );
                painter.drawImage(dst, pic);
                const QRectF textBox(inner.left(), inner.top() + inner.height() * 0.65, inner.width(), inner.height() * 0.35);
                painter.drawText(textBox, Qt::AlignHCenter | Qt::AlignVCenter | Qt::TextWordWrap, label);
            } else {
                painter.drawText(inner, Qt::AlignCenter | Qt::TextWordWrap, label);
            }
        }
    }

    painter.end();
    return true;
}
