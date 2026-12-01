package io.github.jdreioe.wingmate.call;

/** Implemented by CallAudioHelperService, which Shizuku runs as the shell user. Internal to the extension. */
interface ICallAudioHelper {
    /**
     * Legacy v1 entry point kept on transaction 1 for ABI hygiene. Equivalent to
     * [injectForCaller] with excludedUid = -1.
     */
    int inject(int sampleRate, in ParcelFileDescriptor pcm) = 1;

    void stop() = 2;

    /**
     * Streams 16-bit mono PCM from the read end of a pipe into the active cellular call uplink or
     * app microphone input until EOF or stop(). [excludedUid] (or -1) is ignored when matching app
     * recordings so the caller never injects into itself. Returns a CallExtensionSpeakResult code.
     */
    int injectForCaller(int sampleRate, in ParcelFileDescriptor pcm, int excludedUid) = 3;

    /**
     * True when at least one unsilenced app other than [excludedUid] is actively capturing
     * microphone audio using a standard app capture preset.
     */
    boolean hasActiveAppRecording(int excludedUid) = 4;

    /** Shizuku's reserved UserService destroy transaction. */
    void destroy() = 16777114;
}
