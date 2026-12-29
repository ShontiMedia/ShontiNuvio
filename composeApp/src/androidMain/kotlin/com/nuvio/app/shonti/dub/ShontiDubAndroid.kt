package com.nuvio.app.shonti.dub

import android.app.ActivityManager
import android.content.Context
import android.content.res.AssetManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.nuvio.app.shonti.ShontiStorage
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Runs the dub on Android: which phones may try it, its model files, and the playback in progress. */
internal object ShontiDubAndroid : ShontiDubPlatform {
    private const val TAG = "ShontiDub"
    private const val KEY_SPEED = "shonti_dub_speed"

    /** Phones sold as 6 GB report about 5.5. Both models take about 700 MB next to the film. */
    private const val MIN_RAM_BYTES = 5_300_000_000L

    /** Seconds of speech made per second. Under this the voice would fall behind in busy scenes. */
    private const val MIN_SPEED = 1.8f

    private lateinit var directory: File
    private lateinit var assets: AssetManager
    private val downloading = AtomicBoolean(false)
    @Volatile private var cancelled = false
    val pitch = ShontiDubPitch()
    private var speaker: ShontiDubSpeaker? = null

    fun initialize(context: Context) {
        if (ShontiDub.platform != null) return
        assets = context.applicationContext.assets
        directory = File(context.applicationContext.filesDir, "shonti-dub/v1")
        val downloaded = ShontiDubModels.isReady(directory)
        ShontiDub.install(
            this,
            ShontiDubState(
                supported = isStrong(context),
                sizeMb = ShontiDubModels.missingMb(directory),
                downloaded = downloaded,
                tooSlow = downloaded && ShontiStorage.getString(KEY_SPEED)?.toFloatOrNull()?.let { it < MIN_SPEED } == true,
            ),
        )
    }

    private fun isStrong(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        return Process.is64Bit() && "arm64-v8a" in Build.SUPPORTED_ABIS && !manager.isLowRamDevice &&
            memory.totalMem >= MIN_RAM_BYTES && Runtime.getRuntime().availableProcessors() >= 6
    }

    override fun download() {
        if (!downloading.compareAndSet(false, true)) return
        cancelled = false
        ShontiDub.update { it.copy(downloading = true, progress = 0f, downloadFailed = false, tooSlow = false) }
        Thread({
            Process.setThreadPriority(5)
            val failure = runCatching {
                ShontiDubModels.download(directory, { cancelled }) { progress ->
                    ShontiDub.update { it.copy(progress = progress) }
                }
                val speed = measure()
                Log.i(TAG, "speed ${"%.1f".format(java.util.Locale.US, speed)}x")
                ShontiStorage.putString(KEY_SPEED, speed.toString())
                ShontiDub.update { it.copy(tooSlow = speed < MIN_SPEED) }
            }.exceptionOrNull()
            if (failure != null) Log.w(TAG, "download: ${failure.message}")
            downloading.set(false)
            ShontiDub.update {
                it.copy(
                    downloading = false,
                    sizeMb = ShontiDubModels.missingMb(directory),
                    downloaded = failure == null && ShontiDubModels.isReady(directory),
                    downloadFailed = failure != null && !cancelled,
                )
            }
        }, "ShontiDubDownload").apply { isDaemon = true }.start()
    }

    /** Times a typical line, after one that warms the models up. */
    private fun measure(): Float = ShontiDubSynth(directory).use { synth ->
        var speed = 0f
        repeat(2) {
            val start = SystemClock.elapsedRealtime()
            val ipa = synth.pronounce(
                "אני לא יודע מה קרה שם אתמול בלילה, אבל אני חייב לברר את זה.", ShontiDubGender.MAN, ShontiDubGender.UNKNOWN,
            )
            val samples = synth.speak(ipa, ShontiDubVoice.DANIEL, 10f)
            val seconds = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1) / 1_000f
            speed = samples.size.toFloat() / ShontiDubSynth.SAMPLE_RATE / seconds
        }
        speed
    }

    override fun cancelDownload() {
        cancelled = true
    }

    override fun delete() {
        if (downloading.get()) return
        stop()
        ShontiDub.setEnabled(false)
        directory.deleteRecursively()
        ShontiStorage.putString(KEY_SPEED, null)
        ShontiDub.update { it.copy(downloaded = false, sizeMb = ShontiDubModels.missingMb(directory), tooSlow = false, downloadFailed = false) }
    }

    @Synchronized
    override fun speak(lines: List<ShontiDubLine>, voices: ShontiDubVoices, duck: (Float) -> Unit) {
        val current = speaker ?: ShontiDubSpeaker(directory, pitch, { assets.open("shonti-dub/${ShontiDubModels.SEX_GRAPH}") }) { activity ->
            ShontiDub.update { it.copy(activity = activity) }
        }.also {
            speaker = it
            it.start()
        }
        current.speak(lines, voices, duck)
    }

    override fun position(positionMs: Long, playing: Boolean, speed: Float) {
        speaker?.position(positionMs, playing, speed)
    }

    @Synchronized
    override fun stop() {
        speaker?.stop()
        speaker = null
        ShontiDub.update { it.copy(activity = ShontiDubActivity.IDLE) }
    }
}
