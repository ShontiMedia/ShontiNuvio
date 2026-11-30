package com.nuvio.app.shonti

import android.content.Context
import android.content.SharedPreferences

internal actual object ShontiStorage {
    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences("shonti_build", Context.MODE_PRIVATE)
    }

    actual fun getString(key: String): String? = preferences?.getString(key, null)

    actual fun putString(key: String, value: String?) {
        preferences?.edit()?.apply { if (value == null) remove(key) else putString(key, value) }?.apply()
    }
}
