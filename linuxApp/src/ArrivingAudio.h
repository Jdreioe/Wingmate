#pragma once

#include <QByteArray>
#include <QMutex>
#include <QWaitCondition>
#include <QtEndian>

#include <functional>

/** MP3 or WAV that is still being received: the network thread appends while the player reads. */
class ArrivingAudio {
public:
    void append(const QByteArray& audio) {
        QMutexLocker lock(&m_mutex);
        m_audio += audio;
        m_changed.wakeAll();
    }

    /** No more audio will come. An incomplete clip must go silent instead of playing on. */
    void end(bool complete) {
        QMutexLocker lock(&m_mutex);
        m_state = complete ? State::Complete : State::Broken;
        m_changed.wakeAll();
    }

    /** Takes up to [limit] bytes, waiting at most [waitMs] when none have arrived yet. */
    QByteArray take(qsizetype limit, unsigned long waitMs) {
        QMutexLocker lock(&m_mutex);
        if (m_taken == m_audio.size() && m_state == State::Arriving) m_changed.wait(&m_mutex, waitMs);
        const QByteArray audio = m_audio.mid(m_taken, limit);
        m_taken += audio.size();
        return audio;
    }

    /** The whole clip for a player that could not use it bit by bit. Empty when it broke off or was [cancelled]. */
    QByteArray waitForClip(const std::function<bool()>& cancelled) {
        QMutexLocker lock(&m_mutex);
        while (m_state == State::Arriving && !cancelled()) m_changed.wait(&m_mutex, 20);
        return m_state == State::Complete && !cancelled() ? m_audio : QByteArray();
    }

    /** The size of the header in front of the samples when this is WAV. */
    static constexpr int wavHeaderBytes = 44;

    /** The sample rate when this is WAV, or 0 for MP3. The first append must hold a whole WAV header. */
    quint32 wavSampleRate() const {
        QMutexLocker lock(&m_mutex);
        if (m_audio.size() < wavHeaderBytes || !m_audio.startsWith("RIFF")) return 0;
        return qFromLittleEndian<quint32>(m_audio.constData() + 24);
    }

    bool broken() const {
        QMutexLocker lock(&m_mutex);
        return m_state == State::Broken;
    }

    /** Everything was received and taken, or the clip broke off. */
    bool finished() const {
        QMutexLocker lock(&m_mutex);
        return m_state == State::Broken || (m_state == State::Complete && m_taken == m_audio.size());
    }

private:
    enum class State { Arriving, Complete, Broken };
    mutable QMutex m_mutex;
    QWaitCondition m_changed;
    QByteArray m_audio;
    qsizetype m_taken = 0;
    State m_state = State::Arriving;
};
