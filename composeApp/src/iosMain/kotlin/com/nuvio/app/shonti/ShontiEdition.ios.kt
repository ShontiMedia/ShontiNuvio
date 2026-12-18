package com.nuvio.app.shonti

import platform.Foundation.NSBundle
import platform.Foundation.NSUserDefaults

internal actual object ShontiEdition {
    private const val KEY = "shonti_edition"
    private var english: Boolean? = null

    actual val isEnglish: Boolean
        get() {
            english?.let { return it }
            val defaults = NSUserDefaults.standardUserDefaults
            val edition = defaults.stringForKey(KEY) ?: run {
                val fromIpa = (NSBundle.mainBundle.objectForInfoDictionaryKey("ShontiEdition") as? String)?.lowercase()
                val value = if (fromIpa == "en") "en" else "he"
                defaults.setObject(value, forKey = KEY)
                value
            }
            return (edition == "en").also { english = it }
        }
}
