@file:androidx.annotation.OptIn(UnstableApi::class)

package com.nuvio.app.features.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableBitArray
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.AacUtil
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.ElementaryStreamReader
import androidx.media3.extractor.ts.TsPayloadReader

/*
 * Kotlin port of Media3 1.9.0's LatmReader (Copyright 2017 The Android Open Source Project,
 * Apache-2.0) with ARVIO's fixes (ProdigyV21/ARVIO, Apache-2.0), used for Live TV only. Cable and
 * satellite channels (DVB re-broadcasts) send HE-AAC as LATM/LOAS with audioMuxVersion 1; Media3
 * never outputs a format for that version, so the channel loads forever. Changes from Media3:
 * - audioMuxVersion 1 also outputs the track format;
 * - a frame that cannot be parsed is dropped instead of failing the stream;
 * - HE-AAC (explicit SBR/PS) frames advance the clock by 2048 samples.
 */
internal class LiveLatmReader(
    private val language: String?,
    private val roleFlags: Int,
    private val containerMimeType: String,
) : ElementaryStreamReader {

    private val sampleDataBuffer = ParsableByteArray(INITIAL_BUFFER_SIZE)
    private val sampleBitArray = ParsableBitArray(sampleDataBuffer.data)

    private var output: TrackOutput? = null
    private var formatId: String? = null
    private var format: Format? = null

    private var state = STATE_FINDING_SYNC_1
    private var bytesRead = 0
    private var sampleSize = 0
    private var secondHeaderByte = 0
    private var timeUs = C.TIME_UNSET

    private var streamMuxRead = false
    private var audioMuxVersionA = 0
    private var numSubframes = 0
    private var frameLengthType = 0
    private var otherDataPresent = false
    private var otherDataLenBits = 0L
    private var sampleRateHz = 0
    private var sampleDurationUs = 0L
    private var channelCount = 0
    private var codecs: String? = null

    override fun seek() {
        state = STATE_FINDING_SYNC_1
        timeUs = C.TIME_UNSET
        streamMuxRead = false
    }

    override fun createTracks(extractorOutput: ExtractorOutput, idGenerator: TsPayloadReader.TrackIdGenerator) {
        idGenerator.generateNewId()
        output = extractorOutput.track(idGenerator.trackId, C.TRACK_TYPE_AUDIO)
        formatId = idGenerator.formatId
    }

    override fun packetStarted(pesTimeUs: Long, flags: Int) {
        timeUs = pesTimeUs
    }

    override fun consume(data: ParsableByteArray) {
        val output = checkNotNull(output) { "createTracks was not called" }
        while (data.bytesLeft() > 0) {
            when (state) {
                STATE_FINDING_SYNC_1 -> if (data.readUnsignedByte() == SYNC_BYTE_FIRST) state = STATE_FINDING_SYNC_2
                STATE_FINDING_SYNC_2 -> {
                    val secondByte = data.readUnsignedByte()
                    if (secondByte and SYNC_BYTE_SECOND == SYNC_BYTE_SECOND) {
                        secondHeaderByte = secondByte
                        state = STATE_READING_HEADER
                    } else if (secondByte != SYNC_BYTE_FIRST) {
                        state = STATE_FINDING_SYNC_1
                    }
                }
                STATE_READING_HEADER -> {
                    sampleSize = ((secondHeaderByte and SYNC_BYTE_SECOND.inv()) shl 8) or data.readUnsignedByte()
                    if (sampleSize > sampleDataBuffer.data.size) resetBufferForSize(sampleSize)
                    bytesRead = 0
                    state = STATE_READING_SAMPLE
                }
                STATE_READING_SAMPLE -> {
                    val bytesToRead = minOf(data.bytesLeft(), sampleSize - bytesRead)
                    data.readBytes(sampleBitArray.data, bytesRead, bytesToRead)
                    bytesRead += bytesToRead
                    if (bytesRead == sampleSize) {
                        sampleBitArray.setPosition(0)
                        try {
                            parseAudioMuxElement(sampleBitArray, output)
                        } catch (_: ParserException) {
                            streamMuxRead = false
                        } catch (_: IllegalStateException) {
                            streamMuxRead = false
                        } catch (_: IllegalArgumentException) {
                            streamMuxRead = false
                        }
                        state = STATE_FINDING_SYNC_1
                    }
                }
                else -> throw IllegalStateException()
            }
        }
    }

    override fun packetFinished(isEndOfInput: Boolean) = Unit

    private fun malformed(): ParserException =
        ParserException.createForMalformedContainer(/* message= */ null, /* cause= */ null)

    /** AudioMuxElement, ISO/IEC 14496-3:2009 1.7.3.1, Table 1.41. */
    private fun parseAudioMuxElement(data: ParsableBitArray, output: TrackOutput) {
        val useSameStreamMux = data.readBit()
        if (!useSameStreamMux) {
            streamMuxRead = true
            parseStreamMuxConfig(data, output)
        } else if (!streamMuxRead) {
            return
        }
        if (audioMuxVersionA != 0) throw malformed()
        if (numSubframes != 0) throw malformed()
        val muxSlotLengthBytes = parsePayloadLengthInfo(data)
        parsePayloadMux(data, muxSlotLengthBytes, output)
        if (otherDataPresent) data.skipBits(otherDataLenBits.toInt())
    }

    /** StreamMuxConfig, ISO/IEC 14496-3:2009 1.7.3.1, Table 1.42. */
    private fun parseStreamMuxConfig(data: ParsableBitArray, output: TrackOutput) {
        val audioMuxVersion = data.readBits(1)
        audioMuxVersionA = if (audioMuxVersion == 1) data.readBits(1) else 0
        if (audioMuxVersionA != 0) throw malformed()
        if (audioMuxVersion == 1) latmGetValue(data) // taraBufferFullness
        if (!data.readBit()) throw malformed()
        numSubframes = data.readBits(6)
        val numProgram = data.readBits(4)
        val numLayer = data.readBits(3)
        if (numProgram != 0 || numLayer != 0) throw malformed()
        if (audioMuxVersion == 0) {
            val startPosition = data.position
            val readBits = parseAudioSpecificConfig(data)
            data.setPosition(startPosition)
            val initData = ByteArray((readBits + 7) / 8)
            data.readBits(initData, 0, readBits)
            outputFormat(initData, output)
        } else {
            val ascLen = latmGetValue(data).toInt()
            // Version 1 (DVB broadcasters) also has to output the format.
            val startPosition = data.position
            val bitsRead = parseAudioSpecificConfig(data)
            data.setPosition(startPosition)
            val initData = ByteArray((bitsRead + 7) / 8)
            data.readBits(initData, 0, bitsRead)
            outputFormat(initData, output)
            data.skipBits(ascLen - bitsRead) // fillBits
        }
        parseFrameLength(data)
        otherDataPresent = data.readBit()
        otherDataLenBits = 0
        if (otherDataPresent) {
            if (audioMuxVersion == 1) {
                otherDataLenBits = latmGetValue(data)
            } else {
                do {
                    val otherDataLenEsc = data.readBit()
                    otherDataLenBits = (otherDataLenBits shl 8) + data.readBits(8)
                } while (otherDataLenEsc)
            }
        }
        if (data.readBit()) data.skipBits(8) // crcCheckSum
    }

    private fun outputFormat(initData: ByteArray, output: TrackOutput) {
        val newFormat = Format.Builder()
            .setId(formatId)
            .setContainerMimeType(containerMimeType)
            .setSampleMimeType(MimeTypes.AUDIO_AAC)
            .setCodecs(codecs)
            .setChannelCount(channelCount)
            .setSampleRate(sampleRateHz)
            .setInitializationData(listOf(initData))
            .setLanguage(language)
            .setRoleFlags(roleFlags)
            .build()
        if (newFormat != format) {
            format = newFormat
            sampleDurationUs = C.MICROS_PER_SECOND * samplesPerFrame(initData) / newFormat.sampleRate
            output.format(newFormat)
        }
    }

    private fun parseFrameLength(data: ParsableBitArray) {
        frameLengthType = data.readBits(3)
        when (frameLengthType) {
            0 -> data.skipBits(8) // latmBufferFullness
            1 -> data.skipBits(9) // frameLength
            3, 4, 5 -> data.skipBits(6) // CELPframeLengthTableIndex
            6, 7 -> data.skipBits(1) // HVXCframeLengthTableIndex
            else -> throw malformed() // reserved: drop the frame
        }
    }

    private fun parseAudioSpecificConfig(data: ParsableBitArray): Int {
        val bitsLeft = data.bitsLeft()
        val config = AacUtil.parseAudioSpecificConfig(data, /* forceReadToEnd= */ true)
        codecs = config.codecs
        sampleRateHz = config.sampleRateHz
        channelCount = config.channelCount
        return bitsLeft - data.bitsLeft()
    }

    private fun parsePayloadLengthInfo(data: ParsableBitArray): Int {
        if (frameLengthType != 0) throw malformed()
        var muxSlotLengthBytes = 0
        do {
            val tmp = data.readBits(8)
            muxSlotLengthBytes += tmp
        } while (tmp == 255)
        return muxSlotLengthBytes
    }

    private fun parsePayloadMux(data: ParsableBitArray, muxLengthBytes: Int, output: TrackOutput) {
        val bitPosition = data.position
        if (bitPosition and 0x07 == 0) {
            sampleDataBuffer.setPosition(bitPosition shr 3)
        } else {
            // LATM framing is not supported by MediaCodec: byte-align the sample first.
            data.readBits(sampleDataBuffer.data, 0, muxLengthBytes * 8)
            sampleDataBuffer.setPosition(0)
        }
        output.sampleData(sampleDataBuffer, muxLengthBytes)
        check(timeUs != C.TIME_UNSET)
        output.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, muxLengthBytes, 0, null)
        timeUs += sampleDurationUs
    }

    private fun resetBufferForSize(newSize: Int) {
        sampleDataBuffer.reset(newSize)
        sampleBitArray.reset(sampleDataBuffer.data)
    }

    private companion object {
        const val STATE_FINDING_SYNC_1 = 0
        const val STATE_FINDING_SYNC_2 = 1
        const val STATE_READING_HEADER = 2
        const val STATE_READING_SAMPLE = 3
        const val INITIAL_BUFFER_SIZE = 1024
        const val SYNC_BYTE_FIRST = 0x56
        const val SYNC_BYTE_SECOND = 0xE0

        fun latmGetValue(data: ParsableBitArray): Long {
            val bytesForValue = data.readBits(2)
            return data.readBits((bytesForValue + 1) * 8).toLong()
        }

        /** With explicit SBR/PS a frame decodes to 2048 samples, else 1024. */
        fun samplesPerFrame(audioSpecificConfig: ByteArray): Int {
            if (audioSpecificConfig.isEmpty()) return 1024
            val audioObjectType = (audioSpecificConfig[0].toInt() and 0xFF) shr 3
            return if (audioObjectType == 5 || audioObjectType == 29) 2048 else 1024
        }
    }
}
