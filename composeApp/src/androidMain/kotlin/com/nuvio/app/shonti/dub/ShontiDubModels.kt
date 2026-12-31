package com.nuvio.app.shonti.dub

import com.nuvio.app.features.audiosync.asr.AsrModelFiles
import com.nuvio.app.features.audiosync.asr.AsrModelFiles.Asset
import com.nuvio.app.features.audiosync.asr.saveVerified
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The dub's model files, downloaded once from their makers' Hugging Face pages when the viewer asks for the dub.
 * Pinned to a commit, size and SHA-256, so the files can't change under us.
 *
 * The man/woman model is a PyTorch weights file. Its graph, which only points into that file, is an asset of the
 * app ([SEX_GRAPH]) and must lie next to it.
 *
 * RenikudPlus and the voice print model (3D-Speaker CAM++): Apache-2.0. BlueV3: MIT, its voices made from
 * LibriTTS-R (CC BY 4.0). Voice gender classifier: MIT. Credits are in composeResources/files/licenses/shonti_dub_NOTICE.md.
 */
internal object ShontiDubModels {
    const val PRONUNCIATION = "renikud.int8.onnx"
    const val DURATION = "duration_predictor_style.onnx"
    const val TEXT = "text_encoder.onnx"
    const val FLOW = "vector_estimator.int8.onnx"
    const val VOCODER = "vocoder.onnx"
    const val VOICE_PRINT = "voice-print.onnx"
    const val SEX_GRAPH = "voice-sex-1.onnx"

    fun voiceFile(voice: ShontiDubVoice) = "voice-${voice.id}.json"

    private const val RENIKUD =
        "https://huggingface.co/notmax123/RenikudPlus/resolve/679c56ca449d41873fb8ff7711ddf7563d28198f/"
    private const val BLUE =
        "https://huggingface.co/notmax123/BlueV3-onnx/resolve/e9fbcd90b01e0f265c176ce00533bb14fc329944/"

    private const val PRINTS =
        "https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/7829dca2f727a909e19d85983779c16db91a8f98/"

    private const val SEX =
        "https://huggingface.co/JaesungHuh/voice-gender-classifier/resolve/db1222153bd60337e900be22add7af180452adc0/"

    private class Remote(val url: String, val asset: Asset)

    private val files = listOf(
        Remote(RENIKUD + "model_int8.onnx", Asset("renikud.int8.onnx", 311_605_741L, "0337468fad56eadf5ecc7becfdf21648a4d668de41de5bc27e860141b5afcadd")),
        Remote(BLUE + "onnx/duration_predictor_style.onnx", Asset("duration_predictor_style.onnx", 1_524_267L, "46197a2c10f06e151adc6dd109082889e6aaf903c46ce25d798eebaa7b07e313")),
        Remote(BLUE + "onnx/text_encoder.onnx", Asset("text_encoder.onnx", 27_951_369L, "9dd84651a48048dce980d9d54c11fd3c04170602fb4f9e66957c08eeee2e55ba")),
        Remote(BLUE + "onnx/vector_estimator.int8.onnx", Asset("vector_estimator.int8.onnx", 66_080_072L, "0f9ac63e1e501a1b4996d508b2c3b1aeb5d4ff4b4e91aa5e46fdbe9dc967f61e")),
        Remote(BLUE + "onnx/vocoder.onnx", Asset("vocoder.onnx", 101_428_551L, "054a700e9ef17d43de203212dca335fa2cd000cd9ca7701df49fcc544b49ccbe")),
        Remote(
            PRINTS + "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
            Asset("voice-print.onnx", 28_281_165L, "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b"),
        ),
        Remote(SEX + "model.safetensors", Asset("voice-sex.safetensors", 61_907_512L, "2d8e0be1fdf159d60d5087416e6f6277c5e30ce9e33a61c767a9a409e6c503c5")),
        Remote(BLUE + "voices/noa.json", Asset("voice-noa.json", 287_992L, "34fea6e7746dc16399640604c8de87564bd759659ee91c536c1d30a3e9bab49d")),
        Remote(BLUE + "voices/maya.json", Asset("voice-maya.json", 288_319L, "e0e1ab7de876c6097b2c3e378ed4add4aef2744d98a7755c38e684f2d3760c41")),
        Remote(BLUE + "voices/shira.json", Asset("voice-shira.json", 288_188L, "b42d26f1cb8d6ae58b0df074eba753442b56291aaf8d6e5ad2ac45ab66efcd53")),
        Remote(BLUE + "voices/tamar.json", Asset("voice-tamar.json", 288_221L, "2ee2bcce78444da3f29417812695ae54d075b95fafaaa05eab40bb1e7ed19766")),
        Remote(BLUE + "voices/yael.json", Asset("voice-yael.json", 288_284L, "d8019210bc57798ae03448ecf71e58538d23a69c0c120f7989fa851fc99d1d5a")),
        Remote(BLUE + "voices/sara.json", Asset("voice-sara.json", 288_412L, "373ff9b480cc74961c0df98f9c7cfad9feff000b5ab08237d0e22844546c97a4")),
        Remote(BLUE + "voices/lily.json", Asset("voice-lily.json", 288_400L, "8e3d320955ff8faf9ee5363111f9883ad476dd60d9919137d2851dd8c1ecefc1")),
        Remote(BLUE + "voices/emma.json", Asset("voice-emma.json", 288_500L, "e547c10547a306d3b81448c56e49a6ab03fababce23f15dc121eee19f4a1e9c4")),
        Remote(BLUE + "voices/daniel.json", Asset("voice-daniel.json", 288_934L, "4114b4183caa2f6336f575d380b877ea23015adc92f8d5184c9fef1b031c143a")),
        Remote(BLUE + "voices/adam.json", Asset("voice-adam.json", 288_306L, "6b296fe8cb515aca19c5e6accdfc755fe9450867cdd2c4a223414b8e7a734d03")),
        Remote(BLUE + "voices/ariel.json", Asset("voice-ariel.json", 288_782L, "ac793ec51a7c4cf9fe4980fe254cbdb04f42ac2fbf37007b6e714a9348b9d6f2")),
        Remote(BLUE + "voices/david.json", Asset("voice-david.json", 288_731L, "07a2f81ac84142602c1c90dcea254af5c8497c4f116f71b2aaa403764c795945")),
        Remote(BLUE + "voices/ethan.json", Asset("voice-ethan.json", 288_722L, "441e9ed43f163784d435353fe8baca5fb90a978450542eb993d6e656ceef3ab0")),
        Remote(BLUE + "voices/jonathan.json", Asset("voice-jonathan.json", 288_527L, "90f38ae4f18f585419c2705ed5ce0099a4e591258f75d5e872536318ff16bcd9")),
        Remote(BLUE + "voices/michael.json", Asset("voice-michael.json", 288_321L, "6ddf319b702b438cc500bee7b85be47cc42d1259282b91428679636e37b2cd91")),
    )

    private val totalBytes = files.sumOf { it.asset.size }

    /** What is left to download, in MB: everything at first, less after a stopped download or an update that adds a model. */
    fun missingMb(directory: File): Int =
        ((files.filterNot { it.present(directory) }.sumOf { it.asset.size } + 999_999) / 1_000_000).toInt()

    fun isReady(directory: File): Boolean = files.all { it.present(directory) }

    private fun Remote.present(directory: File) = File(directory, asset.name).length() == asset.size

    /** Blocking. Finished files are kept, so a new try goes on from there. Throws on failure or cancel. */
    fun download(directory: File, cancelled: () -> Boolean, onProgress: (Float) -> Unit) {
        val missing = files.filterNot { it.present(directory) }
        val needed = missing.sumOf { it.asset.size } + 200_000_000L
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create the model folder")
        if (directory.usableSpace < needed) throw IOException("Not enough free space")
        var done = totalBytes - missing.sumOf { it.asset.size }
        for (file in missing) {
            val connection = connect(file.url)
            try {
                connection.inputStream.use { input ->
                    AsrModelFiles.saveVerified(input, directory, file.asset) { bytes ->
                        if (cancelled()) throw IOException("Cancelled")
                        onProgress((done + bytes).toFloat() / totalBytes)
                    }
                }
            } finally {
                connection.disconnect()
            }
            done += file.asset.size
        }
    }

    /** HttpURLConnection does not follow redirects to another host (Hugging Face to its CDN). */
    private fun connect(url: String): HttpURLConnection {
        var location = URL(url)
        repeat(6) {
            val connection = (location.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
            }
            when (val code = connection.responseCode) {
                200 -> return connection
                in 300..399 -> {
                    val next = connection.getHeaderField("Location")
                    connection.disconnect()
                    location = URL(location, next ?: throw IOException("Redirect without an address"))
                }
                else -> {
                    connection.disconnect()
                    throw IOException("HTTP $code")
                }
            }
        }
        throw IOException("Too many redirects")
    }
}
