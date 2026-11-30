package com.nuvio.app.shonti

/** ShontiNuvio's own small key-value store (built-in build state, debrid track, folder order). */
internal expect object ShontiStorage {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}
