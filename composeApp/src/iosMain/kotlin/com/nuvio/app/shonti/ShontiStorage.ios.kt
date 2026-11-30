package com.nuvio.app.shonti

import platform.Foundation.NSUserDefaults

internal actual object ShontiStorage {
    private fun k(key: String) = "shonti_build_$key"

    actual fun getString(key: String): String? = NSUserDefaults.standardUserDefaults.stringForKey(k(key))

    actual fun putString(key: String, value: String?) {
        if (value == null) {
            NSUserDefaults.standardUserDefaults.removeObjectForKey(k(key))
        } else {
            NSUserDefaults.standardUserDefaults.setObject(value, forKey = k(key))
        }
    }
}
