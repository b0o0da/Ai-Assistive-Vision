package avn.app

import avn.app.camera.FakeFrameSource
import avn.app.core.di.RealSeams
import avn.app.core.di.SeamsModule
import avn.app.core.service.ModuleRegistry
import avn.app.ui.UiDeps
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import javax.inject.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WS03-02/AVN-104: the app graph boots with every seam on its fake (the `-Pavn.realSeams=` config),
 * and the Debug screen's fake wake word and transcript injection reach the bound seams.
 */
@HiltAndroidTest
@UninstallModules(SeamsModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class AllFakesGraphTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @BindValue @JvmField
    val seams: RealSeams = RealSeams.ALL_FAKES

    @Inject lateinit var registry: ModuleRegistry

    @Inject lateinit var ui: UiDeps

    @Before
    fun inject() = hilt.inject()

    @Test
    fun everySeamIsBoundToItsFake() {
        // The engine is the product, not a seam; the pipeline is a caller that wires seams together.
        val notSeams = setOf("engine", "detection_pipeline")
        val real = registry.modules
            .filterKeys { it !in notSeams }
            .filterValues { !it.javaClass.simpleName.startsWith("Fake") }
            .mapValues { it.value.javaClass.simpleName }
        assertEquals(emptyMap<String, String>(), real)
        assertTrue(registry.frameSource is FakeFrameSource)
    }

    @Test
    fun debugButtonsFireAFakeWakeWordAndInjectATranscript() = runBlocking {
        // The Debug screen holds the same singletons the service uses, so its buttons drive the real flow.
        assertSame(ui.wakeWord, registry.wakeWord)
        assertSame(ui.stt, registry.sttEngine)

        val wake = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(1_000) { registry.wakeWord.wakes.first() } }
        ui.wakeWord.trigger()
        assertNotNull(wake.await())

        ui.stt.inject("what is in front of me")
        assertEquals("what is in front of me", registry.sttEngine.listen(1_000)?.text)
    }
}
