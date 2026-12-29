// Presses Speak through the real controller for speech_latency.py. Reads one command per line
// from stdin and answers on stdout. Times are CLOCK_REALTIME seconds, like the script's own.
#include <QGuiApplication>
#include <QSocketNotifier>

#include <chrono>
#include <iostream>
#include <string>

#include "WingmateController.h"

namespace {
void answer(const QString& line) {
    std::cout << line.toStdString() << std::endl;
}

QString now() {
    const auto time = std::chrono::system_clock::now().time_since_epoch();
    return QString::number(std::chrono::duration<double>(time).count(), 'f', 6);
}
}

int main(int argc, char** argv) {
    std::ios::sync_with_stdio(false);  // otherwise in_avail() below misses buffered commands
    QGuiApplication app(argc, argv);
    if (argc != 2) {
        std::cerr << "usage: wingmate-speech-latency-driver <throwaway data directory>\n";
        return 2;
    }
    WingmateController controller(QString::fromLocal8Bit(argv[1]));
    QObject::connect(&controller, &WingmateController::bootstrappedChanged, &app, [&] {
        if (controller.bootstrapped()) answer(QStringLiteral("ready"));
    });
    QObject::connect(&controller, &WingmateController::voicesChanged, &app, [&] {
        answer(QStringLiteral("voice ") + controller.selectedVoice().value(QStringLiteral("name")).toString());
    });
    QObject::connect(&controller, &WingmateController::cloudConfigSaved, &app, [](const QString&, bool saved, const QString& problem) {
        if (!saved) answer(QStringLiteral("failed ") + problem);
    });

    QSocketNotifier input(0, QSocketNotifier::Read);
    QObject::connect(&input, &QSocketNotifier::activated, &app, [&] {
        // Commands can arrive together, and the notifier only reports unread input once.
        do {
            std::string raw;
            if (!std::getline(std::cin, raw)) return app.quit();
            const QString line = QString::fromStdString(raw);
            const QString command = line.section(QLatin1Char(' '), 0, 0);
            const QString value = line.section(QLatin1Char(' '), 1);
            if (command == QLatin1String("key")) controller.saveElevenLabsConfig(value);
            else if (command == QLatin1String("engine")) controller.setTtsEngine(value);
            else if (command == QLatin1String("cache")) controller.setSpeechCacheLimit(value);
            else if (command == QLatin1String("clear")) controller.clearSpeechCache();
            else if (command == QLatin1String("stop")) controller.stopSpeech();
            else if (command == QLatin1String("speak")) {
                const QString tapped = now();
                controller.speakDirectText(value);
                answer(QStringLiteral("tap ") + tapped);
            }
        } while (std::cin.rdbuf()->in_avail() > 0);
    });
    controller.bootstrap();
    return app.exec();
}
