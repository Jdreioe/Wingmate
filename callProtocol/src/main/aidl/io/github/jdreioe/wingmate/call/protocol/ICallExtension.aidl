package io.github.jdreioe.wingmate.call.protocol;

/**
 * Bound by Wingmate to speak into cellular calls through the Wingmate Call extension.
 *
 * Bind with CallExtensionProtocol.bindIntent(). Every call throws SecurityException unless the
 * caller is an allowlisted Wingmate build. Transaction ids are fixed so older and newer builds
 * of the two apps stay compatible; only ever append methods.
 */
interface ICallExtension {
    /** CallExtensionProtocol.VERSION of the extension. */
    int getProtocolVersion() = 1;

    /** A CallExtensionStatus code. */
    int getStatus() = 2;

    /** Asks Shizuku to show its permission prompt. No-op unless status is SHIZUKU_PERMISSION_REQUIRED. */
    void requestShizukuPermission() = 3;

    /**
     * Plays an encoded audio file (MP3, WAV, ...) into the active call and blocks until it has
     * finished or was stopped. Returns a CallExtensionSpeakResult code. Call off the main thread.
     */
    int speak(in ParcelFileDescriptor audio) = 4;

    /** Stops the clip a concurrent speak() is playing. */
    void stop() = 5;
}
