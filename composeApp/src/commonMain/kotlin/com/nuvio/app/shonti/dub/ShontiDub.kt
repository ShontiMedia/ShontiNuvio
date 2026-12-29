package com.nuvio.app.shonti.dub

import com.nuvio.app.shonti.ShontiStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the local Hebrew dub can do on this phone and what it is doing now. */
internal data class ShontiDubState(
    /** The phone is strong enough to try. False everywhere the dub is not built (iPhone). */
    val supported: Boolean = false,
    val sizeMb: Int = 0,
    val downloaded: Boolean = false,
    val downloading: Boolean = false,
    /** 0..1 while downloading. */
    val progress: Float = 0f,
    val downloadFailed: Boolean = false,
    /** The voice was timed on this phone and can't keep up with a film. */
    val tooSlow: Boolean = false,
    val activity: ShontiDubActivity = ShontiDubActivity.IDLE,
    val obstacle: ShontiDubObstacle = ShontiDubObstacle.NONE,
)

internal enum class ShontiDubActivity { IDLE, LOADING, SPEAKING, FAILED }

/** Why the dub that is turned on can't speak in this playback. */
internal enum class ShontiDubObstacle { NONE, NO_HEBREW_SUBTITLES, OTHER_PLAYER }

/** The viewer's chosen voices; with [perCharacter] every other character gets one of the rest. */
internal data class ShontiDubVoices(val woman: ShontiDubVoice, val man: ShontiDubVoice, val perCharacter: Boolean)

/** The part that runs on the device; installed by the platform at app start. */
internal interface ShontiDubPlatform {
    fun download()
    fun cancelDownload()
    fun delete()

    /** Starts, or continues with new [lines] after a sync change. Times include every subtitle shift. */
    fun speak(lines: List<ShontiDubLine>, voices: ShontiDubVoices, duck: (Float) -> Unit)
    fun position(positionMs: Long, playing: Boolean, speed: Float)
    fun stop()
}

/**
 * The local AI dub: a Hebrew voice made on the phone reads the Hebrew subtitles over the film's lowered audio.
 * Nothing is sent anywhere and no audio is stored; only the model files stay on the phone.
 */
internal object ShontiDub {
    private const val KEY_ENABLED = "shonti_dub_enabled"
    private const val KEY_HIDE_SUBTITLES = "shonti_dub_hide_subtitles"
    private const val KEY_PER_CHARACTER = "shonti_dub_voice_per_character"
    private const val KEY_WOMAN = "shonti_dub_voice_woman"
    private const val KEY_MAN = "shonti_dub_voice_man"

    private val _state = MutableStateFlow(ShontiDubState())
    val state: StateFlow<ShontiDubState> = _state.asStateFlow()

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _hideSubtitles = MutableStateFlow(false)

    /** Our subtitle isn't drawn while the dub reads it: some films already have Hebrew burned into the picture. */
    val hideSubtitles: StateFlow<Boolean> = _hideSubtitles.asStateFlow()

    private val _perCharacter = MutableStateFlow(true)

    /** Each character gets a voice of his own. Off: one woman's voice and one man's voice for everybody. */
    val perCharacter: StateFlow<Boolean> = _perCharacter.asStateFlow()

    private val _woman = MutableStateFlow(ShontiDubVoice.NOA)
    val woman: StateFlow<ShontiDubVoice> = _woman.asStateFlow()

    private val _man = MutableStateFlow(ShontiDubVoice.DANIEL)
    val man: StateFlow<ShontiDubVoice> = _man.asStateFlow()

    var platform: ShontiDubPlatform? = null
        private set

    /** Off until the viewer turns it on. Call after [ShontiStorage] is ready. */
    fun install(platform: ShontiDubPlatform, state: ShontiDubState) {
        this.platform = platform
        _enabled.value = ShontiStorage.getString(KEY_ENABLED) == "true"
        _hideSubtitles.value = ShontiStorage.getString(KEY_HIDE_SUBTITLES) == "true"
        _perCharacter.value = ShontiStorage.getString(KEY_PER_CHARACTER) != "false"
        ShontiDubVoice.women.firstOrNull { it.id == ShontiStorage.getString(KEY_WOMAN) }?.let { _woman.value = it }
        ShontiDubVoice.men.firstOrNull { it.id == ShontiStorage.getString(KEY_MAN) }?.let { _man.value = it }
        _state.value = state
    }

    fun update(change: (ShontiDubState) -> ShontiDubState) {
        while (true) {
            val before = _state.value
            if (_state.compareAndSet(before, change(before))) return
        }
    }

    fun setEnabled(enabled: Boolean) {
        _enabled.value = enabled
        ShontiStorage.putString(KEY_ENABLED, enabled.toString())
    }

    fun setHideSubtitles(hide: Boolean) {
        _hideSubtitles.value = hide
        ShontiStorage.putString(KEY_HIDE_SUBTITLES, hide.toString())
    }

    fun setPerCharacter(on: Boolean) {
        _perCharacter.value = on
        ShontiStorage.putString(KEY_PER_CHARACTER, on.toString())
    }

    fun setVoice(voice: ShontiDubVoice) {
        val woman = voice.gender == ShontiDubGender.WOMAN
        (if (woman) _woman else _man).value = voice
        ShontiStorage.putString(if (woman) KEY_WOMAN else KEY_MAN, voice.id)
    }
}
