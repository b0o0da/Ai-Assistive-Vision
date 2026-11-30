package avn.app.vision

import android.graphics.Bitmap
import java.util.Random
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * WS08-02: an aligned [FACE_INPUT_PX] x [FACE_INPUT_PX] face in, a fixed-length, L2-normalised
 * embedding out (docs/face-model-spike.md). Only the embedding is kept or sent (with
 * [modelVersion], as `/faces/enroll` and `/faces/match` require); the face bitmap is never stored
 * or logged. Faces are opt-in only.
 */
interface FaceEmbedder {
    val dimension: Int
    val modelVersion: String

    fun embed(face: Bitmap): FloatArray
}

const val FACE_INPUT_PX = 112

/**
 * Deterministic stand-in until a licensed MobileFaceNet export exists (spike recommendation,
 * 128-d). Same pixels give the same vector; a fixture id gives a fixed vector via [vectorFor], so
 * tests can name a person without any image. Different inputs give near-orthogonal vectors.
 */
@Singleton
class FakeFaceEmbedder @Inject constructor() : FaceEmbedder {
    override val dimension = 128
    override val modelVersion = "fake-mobilefacenet-128"

    override fun embed(face: Bitmap): FloatArray {
        require(face.width == FACE_INPUT_PX && face.height == FACE_INPUT_PX) {
            "expected an aligned ${FACE_INPUT_PX}x$FACE_INPUT_PX face"
        }
        val pixels = IntArray(FACE_INPUT_PX * FACE_INPUT_PX)
        face.getPixels(pixels, 0, FACE_INPUT_PX, 0, 0, FACE_INPUT_PX, FACE_INPUT_PX)
        return vector(pixels.contentHashCode().toLong())
    }

    /** The fixed vector for a synthetic fixture id, e.g. "person_a". */
    fun vectorFor(fixtureId: String): FloatArray = vector(fixtureId.hashCode().toLong())

    private fun vector(seed: Long): FloatArray {
        val random = Random(seed)
        val v = FloatArray(dimension) { random.nextGaussian().toFloat() }
        val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(dimension) { v[it] / norm }
    }
}
