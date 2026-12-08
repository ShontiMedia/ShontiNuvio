package com.nuvio.stalker

// ShontiNuvio Sports port: the Sports code (from NuvioTVLauncher, GPL-3.0) carries these types on its channel model.
// ShontiNuvio's Live TV has its own Stalker support; these only keep the ported model compiling.

data class StalkerConfig(
    val portalUrl: String,
    val mac: String,
    val username: String = "",
    val password: String = "",
) {
    override fun toString(): String = "StalkerConfig(<redacted>)"
}

data class StalkerStreamRef(
    val providerId: String,
    val command: String,
    val sourceIdentity: String? = null,
) {
    /** A stable text form (channel checks key their saved results on it). */
    fun encode(): String = "stalker:$providerId|$command|${sourceIdentity.orEmpty()}"
}
