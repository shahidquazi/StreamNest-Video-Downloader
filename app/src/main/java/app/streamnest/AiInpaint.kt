package app.streamnest

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import java.net.HttpURLConnection
import java.net.URL
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.ceil

/**
 * Actual neural inpainting using a user-provided 512x512 LaMa FP32 ONNX model.
 * The model is NOT bundled, fetched in secret, or substituted with a blur.
 *
 * Model reference: https://huggingface.co/sapienkit/LaMa-ONNX
 * "image" Float32[1,3,512,512] RGB / 255
 * "mask" Float32[1,1,512,512] binary (1=erase)
 * output Float32[1,3,512,512] RGB in [0,255].
 *
 * Runtime inference is CPU intensive, especially for moving backgrounds.
 */
internal object InpaintModel {
    const val MODEL_FILE = "lama_fp32.onnx"
    const val REFERENCE_URL = "https://huggingface.co/sapienkit/LaMa-ONNX"
    // SHA-256 of the published sapienkit/LaMa-ONNX FP32 weights.
    const val SHA256 = "1faef5301d78db7dda502fe59966957ec4b79dd64e16f03ed96913c7a4eb68d6"

    fun installed(context: Context): File? =
        File(context.filesDir, "ai/$MODEL_FILE").takeIf { it.isFile && it.length() > 10_000_000L }

    const val DOWNLOAD_URL = "https://huggingface.co/sapienkit/LaMa-ONNX/resolve/main/lama_fp32.onnx"

    /** User-initiated HTTPS download, strictly checksum-verified before installation. */
    suspend fun download(context: Context, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val folder = File(context.filesDir, "ai").apply { mkdirs() }
            val temp = File(folder, "$MODEL_FILE.download")
            val target = File(folder, MODEL_FILE)
            require(folder.usableSpace >= 350_000_000L) {
                "At least 350 MB free storage is required to install the AI model."
            }
            temp.delete()
            var current: HttpURLConnection? = null
            try {
                var url = URL(DOWNLOAD_URL)
                var redirects = 0
                while (true) {
                    coroutineContext.ensureActive()
                    val connection = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20_000
                        readTimeout = 45_000
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", "StreamNest-Android/1.8")
                    }
                    current = connection
                    val code = connection.responseCode
                    if (code in listOf(301, 302, 303, 307, 308)) {
                        check(++redirects <= 5) { "AI model download redirected too many times." }
                        val redirect = connection.getHeaderField("Location")
                            ?: throw IllegalStateException("AI model download redirect was invalid.")
                        val next = URL(url, redirect)
                        require(next.protocol.equals("https", ignoreCase = true)) {
                            "AI model download attempted an insecure redirect."
                        }
                        connection.disconnect()
                        url = next
                        continue
                    }
                    check(code == 200) {
                        "AI model server returned HTTP $code."
                    }
                    val size = connection.contentLengthLong
                    check(size <= 350_000_000L || size < 0L) {
                        "Unexpected AI model file size; refusing download."
                    }
                    val digest = MessageDigest.getInstance("SHA-256")
                    var copied = 0L
                    connection.inputStream.use { input ->
                        temp.outputStream().use { output ->
                            val buffer = ByteArray(512 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                copied += count
                                require(copied <= 350_000_000L) {
                                    "AI model download exceeded the maximum allowed size."
                                }
                                digest.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                                if (size > 0L) onProgress((copied * 100.0 / size).toFloat().coerceIn(0f, 99f))
                            }
                        }
                    }
                    check(copied > 10_000_000L) { "AI model download is incomplete." }
                    val fingerprint = digest.digest().joinToString("") { "%02x".format(it) }
                    check(fingerprint == SHA256) {
                        "Downloaded AI model checksum did not match the supported version."
                    }
                    val ort = OrtEnvironment.getEnvironment()
                    OrtSession.SessionOptions().use { options ->
                        ort.createSession(temp.absolutePath, options).use { session ->
                            require("image" in session.inputNames && "mask" in session.inputNames) {
                                "Downloaded model has incorrect ONNX input names."
                            }
                        }
                    }
                    if (target.exists()) target.delete()
                    check(temp.renameTo(target)) { "Could not install verified model." }
                    onProgress(100f)
                    return@withContext target
                }
                @Suppress("UNREACHABLE_CODE")
                error("AI model download could not start.")
            } finally {
                current?.disconnect()
                temp.delete()
            }
        }

    suspend fun importFile(context: Context, uri: Uri): File = withContext(Dispatchers.IO) {
        val folder = File(context.filesDir, "ai").apply { mkdirs() }
        val temp = File(folder, "$MODEL_FILE.part")
        val target = File(folder, MODEL_FILE)
        temp.delete()
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { sink ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                        sink.write(buffer, 0, count)
                    }
                }
            } ?: throw IllegalStateException("Model document cannot be opened.")
            require(temp.length() > 10_000_000L) { "This is not a complete LaMa neural model." }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            require(actual == SHA256) {
                "Model checksum does not match the supported LaMa FP32 model. Check the model source."
            }
            val environment = OrtEnvironment.getEnvironment()
            OrtSession.SessionOptions().use { options ->
                environment.createSession(temp.absolutePath, options).use { session ->
                    require("image" in session.inputNames && "mask" in session.inputNames) {
                        "The model is not the supported two-input LaMa variant."
                    }
                }
            }
            if (target.exists()) target.delete()
            check(temp.renameTo(target)) { "Unable to save the verified model." }
            target
        } finally {
            temp.delete()
        }
    }
}

internal class LaMaInpaint(private val file: File) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
    private val session: OrtSession = env.createSession(file.absolutePath, options)
    private val dimension = 512
    private val plane = dimension * dimension

    init {
        require("image" in session.inputNames && "mask" in session.inputNames) {
            "Model requires image and mask inputs."
        }
    }

    private fun directFloats(length: Int): FloatBuffer =
        ByteBuffer.allocateDirect(length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    /**
     * Coordinates are fractions of the frame and follow the touch-selection rectangle.
     * The source is rescaled to 512x512 only for inference. The result is scaled
     * back to the original frame size; the untouched pixels come from the original.
     */
    fun inpaint(frame: Bitmap, x: Double, y: Double, width: Double, height: Double): Bitmap {
        require(!frame.isRecycled)
        val scaled = Bitmap.createScaledBitmap(frame, dimension, dimension, true)
        val pixels = IntArray(plane)
        scaled.getPixels(pixels, 0, dimension, 0, 0, dimension, dimension)

        val left = (x.coerceIn(0.0, 0.95) * dimension).toInt().coerceIn(0, dimension - 1)
        val top = (y.coerceIn(0.0, 0.95) * dimension).toInt().coerceIn(0, dimension - 1)
        val right = ceil((x + width).coerceIn(0.0, 1.0) * dimension).toInt().coerceIn(left + 1, dimension)
        val bottom = ceil((y + height).coerceIn(0.0, 1.0) * dimension).toInt().coerceIn(top + 1, dimension)

        val image = directFloats(plane * 3)
        val mask = directFloats(plane)
        for (i in pixels.indices) {
            val argb = pixels[i]
            image.put(i, Color.red(argb) / 255f)
            image.put(plane + i, Color.green(argb) / 255f)
            image.put(plane * 2 + i, Color.blue(argb) / 255f)
            val px = i % dimension
            val py = i / dimension
            mask.put(i, if (px in left until right && py in top until bottom) 1f else 0f)
        }

        val tensorImage = OnnxTensor.createTensor(env, image, longArrayOf(1, 3, 512, 512))
        val tensorMask = OnnxTensor.createTensor(env, mask, longArrayOf(1, 1, 512, 512))
        val resultPixels = IntArray(plane)
        try {
            session.run(mapOf("image" to tensorImage, "mask" to tensorMask)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val output = result[0].value as Array<Array<Array<FloatArray>>>
                val rgb = output[0]
                for (i in pixels.indices) {
                    val px = i % dimension
                    val py = i / dimension
                    if (px in left until right && py in top until bottom) {
                        val r = rgb[0][py][px].toInt().coerceIn(0, 255)
                        val g = rgb[1][py][px].toInt().coerceIn(0, 255)
                        val b = rgb[2][py][px].toInt().coerceIn(0, 255)
                        resultPixels[i] = Color.rgb(r, g, b)
                    } else resultPixels[i] = pixels[i]
                }
            }
        } finally {
            tensorImage.close()
            tensorMask.close()
        }

        val rendered = Bitmap.createBitmap(resultPixels, dimension, dimension, Bitmap.Config.ARGB_8888)
        // Preserve all original full-resolution pixels outside the selected region.
        // Previously scaling the entire 512x512 image back caused unintended blur
        // across the whole video, even where no object was selected.
        val finalBitmap = frame.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("Unable to allocate output frame.")
        val src = Rect(left, top, right, bottom)
        val dest = Rect(
            (left.toFloat() / dimension * frame.width).toInt(),
            (top.toFloat() / dimension * frame.height).toInt(),
            kotlin.math.ceil(right.toDouble() / dimension * frame.width).toInt(),
            kotlin.math.ceil(bottom.toDouble() / dimension * frame.height).toInt()
        )
        Canvas(finalBitmap).drawBitmap(rendered, src, dest, Paint(Paint.FILTER_BITMAP_FLAG))
        rendered.recycle()
        if (scaled != frame) scaled.recycle()
        return finalBitmap
    }

    override fun close() {
        session.close()
        options.close()
    }
}
