package com.nuvio.tv.shonti.launcher.phonesetup

/** Why the phone setup did not finish. [id] picks the text on the phone page. */
internal enum class HomeSetupProblem(val id: String) {
    /** The TV's "pair with code" window is not open. */
    NO_PAIRING_WINDOW("window"),
    WRONG_CODE("code"),
    NO_DEBUGGING("debugging"),
    /** Network debugging: nobody approved the question on the TV. */
    NOT_ALLOWED("allow"),
    /** Connected, but the TV did not accept the change. */
    REFUSED("refused"),
    /** Switched on, but the TV has not started the service yet. */
    NOT_RUNNING("restart"),
}

internal class HomeSetupException(val problem: HomeSetupProblem, cause: Throwable? = null) :
    Exception("Home button setup: ${problem.name}", cause)

/** Talks to this TV's own debugging service. Only the full flavor has one, see HomeSetupAdbFactory. */
internal interface HomeSetupAdb {
    /**
     * Connects (pairing first when [code] is given) and switches the Home button service on. Blocking; throws
     * [HomeSetupException]. With no [code] it uses network debugging on port 5555.
     */
    fun enableHomeButton(pairingPort: Int?, code: String?)
}
