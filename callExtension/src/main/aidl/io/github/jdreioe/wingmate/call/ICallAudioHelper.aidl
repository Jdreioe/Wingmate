package io.github.jdreioe.wingmate.call;

/** Implemented by CallAudioHelperService, which Shizuku runs as the shell user. Internal to the extension. */
interface ICallAudioHelper {
    /**
     * Streams 16-bit mono PCM from the read end of a pipe into the call uplink until EOF or
     * stop(). Returns a CallExtensionSpeakResult code.
     */
    int inject(int sampleRate, in ParcelFileDescriptor pcm) = 1;

    void stop() = 2;

    /** Shizuku's reserved UserService destroy transaction. */
    void destroy() = 16777114;
}
