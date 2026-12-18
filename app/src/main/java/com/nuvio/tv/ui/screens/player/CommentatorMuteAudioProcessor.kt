package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * "השתק שדרן" (Shonti, owner 2026-12-18): in sports broadcasts with 5.1 sound the commentator sits in the
 * front-centre channel and the crowd and pitch in the others, so silencing the centre channel leaves the
 * atmosphere without the commentator. Decoded PCM channel order is FL, FR, FC, LFE, ... for 3, 5, 6, 7 and 8
 * channels; 4 channels is quad (no centre) and stereo has none, so those pass through unchanged.
 */
internal class CommentatorMuteAudioProcessor : BaseAudioProcessor() {

    @Volatile
    private var enabled = false

    fun setEnabled(on: Boolean) {
        enabled = on
    }

    fun isEnabled(): Boolean = enabled

    /** True when [channelCount] has a separate centre channel this processor can silence. */
    fun hasCentre(channelCount: Int): Boolean = channelCount == 3 || channelCount >= 5

    override fun isActive(): Boolean = super.isActive() && enabled

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val format = inputAudioFormat
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val channels = format.channelCount
        if (!enabled || !hasCentre(channels)) {
            out.put(inputBuffer)
            out.flip()
            return
        }
        val bytesPerSample = if (format.encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frameBytes = bytesPerSample * channels
        val centreOffset = bytesPerSample * 2
        val start = inputBuffer.position()
        val end = inputBuffer.limit()
        val source = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        out.order(ByteOrder.nativeOrder())
        var frame = start
        while (frame + frameBytes <= end) {
            for (b in 0 until frameBytes) {
                val inCentre = b >= centreOffset && b < centreOffset + bytesPerSample
                out.put(if (inCentre) 0 else source.get(frame + b))
            }
            frame += frameBytes
        }
        // A partial frame at the end (shouldn't happen) is passed on as it is.
        while (frame < end) out.put(source.get(frame++))
        inputBuffer.position(end)
        out.flip()
    }
}
