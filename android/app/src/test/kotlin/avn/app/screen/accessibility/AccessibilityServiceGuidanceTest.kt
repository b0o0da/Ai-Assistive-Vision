package avn.app.screen.accessibility

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import avn.app.core.permissions.PermissionManager
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * WS17-01/AVN-23: service-off is detected and turned into spoken guidance (with the "restricted
 * settings" step for sideloaded builds on Android 13+), and the service stays read-only.
 * Window-event handling is covered by [ActiveWindowTrackerTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccessibilityServiceGuidanceTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val repoRoot = File(System.getProperty("avn.repoRoot"))

    @Test
    fun guidanceIsSilentWhenOnAndAddsRestrictedSettingsOnlyForSideloadedAndroid13Plus() {
        assertNull(AccessibilityGuidance.speech(serviceEnabled = true, sideloaded = true, sdk = 34))
        assertEquals(
            AccessibilityGuidance.ENABLE + AccessibilityGuidance.RESTRICTED,
            AccessibilityGuidance.speech(serviceEnabled = false, sideloaded = true, sdk = 33)
        )
        assertEquals(
            AccessibilityGuidance.ENABLE,
            AccessibilityGuidance.speech(serviceEnabled = false, sideloaded = true, sdk = 32)
        )
        assertEquals(
            AccessibilityGuidance.ENABLE,
            AccessibilityGuidance.speech(serviceEnabled = false, sideloaded = false, sdk = 34)
        )
        assertTrue(AccessibilityGuidance.RESTRICTED.contains("Allow restricted settings"))
    }

    @Test
    fun serviceOffIsDetectedAndSpokenThenSilencedOnceTheUserTurnsItOn() {
        val permissions = PermissionManager(context)
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, null)

        // Robolectric reports no installer, which is how a sideloaded test APK looks on Android 14.
        val off = permissions.accessibilityGuidance()
        assertNotNull(off)
        assertTrue(off!!.contains("Allow restricted settings"))

        val mine = ComponentName(context, AssistantAccessibilityService::class.java).flattenToString()
        Settings.Secure.putString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            "com.other/.Service:$mine"
        )
        assertNull(permissions.accessibilityGuidance())
    }

    /** Read-only: the app may scroll and go back, never click, type, paste or inject gestures. */
    @Test
    fun theAppNeverClicksTypesOrInjectsGestures() {
        val forbidden =
            listOf("ACTION_CLICK", "ACTION_LONG_CLICK", "ACTION_SET_TEXT", "ACTION_PASTE", "dispatchGesture")
        val offenders = File(repoRoot, "android/app/src/main/kotlin").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file -> forbidden.filter { file.readText().contains(it) }.map { "${file.name}: $it" } }
            .toList()
        assertEquals(emptyList<String>(), offenders)

        val config = File(repoRoot, "android/app/src/main/res/xml/accessibility_service_config.xml").readText()
        assertFalse(config.contains("canPerformGestures=\"true\""))
    }
}
