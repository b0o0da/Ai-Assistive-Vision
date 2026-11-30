package avn.app.vision

import android.graphics.Bitmap
import android.graphics.Color
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.io.File
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WS08-02/AVN-138: the [FaceEmbedder] contract, checked on the bound (default, fake) embedder with
 * SYNTHETIC faces only: generated bitmaps and fixture ids, never a real face image.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class FaceEmbedderContractTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @Inject lateinit var embedder: FaceEmbedder

    @Before
    fun inject() = hilt.inject()

    /** A synthetic "face": a colour gradient whose colours depend on [seed]. Not a face, never a photo. */
    private fun syntheticFace(seed: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(FACE_INPUT_PX, FACE_INPUT_PX, Bitmap.Config.ARGB_8888)
        for (y in 0 until FACE_INPUT_PX) {
            for (x in 0 until FACE_INPUT_PX) {
                bitmap.setPixel(x, y, Color.rgb((x * seed) % 256, (y * 3 + seed) % 256, (x + y + seed * 7) % 256))
            }
        }
        return bitmap
    }

    private fun norm(v: FloatArray) = sqrt(v.sumOf { (it * it).toDouble() })

    private fun cosine(a: FloatArray, b: FloatArray) =
        a.indices.sumOf { (a[it] * b[it]).toDouble() } / (norm(a) * norm(b))

    @Test
    fun theFakeIsTheDefaultBinding() {
        assertTrue(embedder is FakeFaceEmbedder)
        assertTrue(embedder.modelVersion.isNotBlank())
        // contracts/schemas/api.schema.json: faces embedding has 64..1024 numbers.
        assertTrue(embedder.dimension in 64..1024)
    }

    @Test
    fun embeddingsHaveAFixedLengthAndUnitNorm() {
        listOf(1, 2, 3).map { embedder.embed(syntheticFace(it)) }.forEach {
            assertEquals(embedder.dimension, it.size)
            assertEquals(1.0, norm(it), 1e-4)
        }
    }

    @Test
    fun theSameInputAlwaysGivesTheSameVector() {
        assertArrayEquals(embedder.embed(syntheticFace(5)), embedder.embed(syntheticFace(5)), 0f)
        val fake = embedder as FakeFaceEmbedder
        assertArrayEquals(fake.vectorFor("person_a"), fake.vectorFor("person_a"), 0f)
    }

    @Test
    fun differentInputsAreFarApart() {
        val fake = embedder as FakeFaceEmbedder
        val vectors = listOf(syntheticFace(1), syntheticFace(2), syntheticFace(3)).map(embedder::embed) +
            listOf("person_a", "person_b", "person_c").map(fake::vectorFor)
        for (i in vectors.indices) {
            for (j in i + 1 until vectors.size) {
                val c = cosine(vectors[i], vectors[j])
                assertTrue("pair $i,$j cosine $c is not below $MAX_COSINE_DIFFERENT", abs(c) < MAX_COSINE_DIFFERENT)
            }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun aFaceThatIsNotAligned112IsRejected() {
        embedder.embed(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888))
    }

    /** No face image may ever be committed: the repo holds no image files under any faces folder. */
    @Test
    fun noFaceImageIsCommitted() {
        val root = File(System.getProperty("avn.repoRoot"))
        val images = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic")
        val faceImages = root.walkTopDown()
            .onEnter { it.name !in setOf(".git", "build", ".gradle", "node_modules", ".kotlin") }
            .filter { it.isFile && it.extension.lowercase() in images && it.path.lowercase().contains("face") }
            .map { it.relativeTo(root).path }
            .toList()
        assertEquals(emptyList<String>(), faceImages)
    }

    private companion object {
        /** Unrelated 128-d vectors sit near 0; a real model's same-person threshold is far higher. */
        const val MAX_COSINE_DIFFERENT = 0.5
    }
}
