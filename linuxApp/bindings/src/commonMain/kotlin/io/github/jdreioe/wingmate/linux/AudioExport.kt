package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Only Speech parts can leave the device, after the desktop confirms the provider. */
@Serializable
internal sealed interface ExportPart {
    @Serializable @SerialName("speech")
    data class Speech(val engine: TtsEngine, val text: String, val voice: Voice) : ExportPart

    @Serializable @SerialName("recording")
    data class Recording(val path: String) : ExportPart

    @Serializable @SerialName("pause")
    data class Pause(val millis: Long) : ExportPart
}
