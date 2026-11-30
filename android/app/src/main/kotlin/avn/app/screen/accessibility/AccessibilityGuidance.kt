package avn.app.screen.accessibility

/**
 * WS17-01: what the assistant says when its accessibility service is off. The user never looks at
 * the screen, so the steps are spoken for a sighted helper. Spoken through the engine, never directly.
 */
object AccessibilityGuidance {
    const val ENABLE =
        "Screen reading is off. Please ask someone to open Settings, then Accessibility, " +
            "then Installed apps, then AVN Assistant, and turn it on."

    /**
     * Android 13 and later block accessibility for apps installed outside an app store (our
     * sideloaded test builds): the switch stays greyed out until "restricted settings" are allowed.
     */
    const val RESTRICTED =
        " If the switch is greyed out, first open Settings, then Apps, then AVN Assistant, " +
            "tap the menu in the top corner and choose Allow restricted settings."

    /** First Android version with restricted settings for sideloaded apps (Android 13, API 33). */
    const val RESTRICTED_SETTINGS_SDK = 33

    /** Null when the service is on; otherwise the sentence to speak. */
    fun speech(serviceEnabled: Boolean, sideloaded: Boolean, sdk: Int): String? = when {
        serviceEnabled -> null
        sideloaded && sdk >= RESTRICTED_SETTINGS_SDK -> ENABLE + RESTRICTED
        else -> ENABLE
    }
}
