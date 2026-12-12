package app.thaivocab.recorder.sign

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import app.thaivocab.core.sync.HttpException
import app.thaivocab.core.sync.Login
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Loads sign photos, sends them to the "read-sign" server function, and saves cut-outs. */
class SignReader(private val context: Context) {

    /** A new empty file for the camera, and the content URI that the camera writes to. */
    fun newCameraTarget(): Uri {
        val dir = File(context.cacheDir, "photos").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // keep only the newest photo
        val file = File(dir, "sign-${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    /**
     * The photo at [uri], at most [MAX_SIDE] pixels on the long side. ImageDecoder applies
     * the EXIF rotation, so the boxes from the server match the picture on screen.
     */
    suspend fun load(uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val scale = min(1f, MAX_SIDE.toFloat() / max(info.size.width, info.size.height))
            decoder.setTargetSize((info.size.width * scale).roundToInt(), (info.size.height * scale).roundToInt())
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // needed for compress() and createBitmap()
        }
    }

    /**
     * Deletes the camera photo at [uri], a file in cacheDir/photos that [newCameraTarget]
     * made. Does nothing for other URIs, for example a photo from the gallery.
     */
    fun deleteCameraFile(uri: Uri) {
        if (uri.authority != "${context.packageName}.files") return
        val name = uri.lastPathSegment ?: return
        if (!name.startsWith("sign-") || !name.endsWith(".jpg") || '/' in name) return
        File(File(context.cacheDir, "photos"), name).delete()
    }

    /** Sends [photo] to the server and returns the phrases on the sign. */
    suspend fun read(photo: Bitmap): List<SignPhrase> = withContext(Dispatchers.IO) {
        val jpeg = ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val body = JSONObject().put("image", Base64.encodeToString(jpeg, Base64.NO_WRAP))
        val login = Login.get(context)
        val answer = try {
            login.api.function(login.token(), "read-sign", body, readTimeoutMs = 90_000)
        } catch (e: HttpException) {
            if (e.code != 401) throw e
            login.forget() // the access token ran out: get a new one and try once more
            login.api.function(login.token(), "read-sign", body, readTimeoutMs = 90_000)
        }
        parsePhrases(answer)
    }

    /** Saves the area of [box] in [photo] as PNG in [file]. */
    fun saveCutOut(photo: Bitmap, box: SignBox, file: File) {
        val r = cropRect(box, photo.width, photo.height)
        val cut = Bitmap.createBitmap(photo, r.left, r.top, r.right - r.left, r.bottom - r.top)
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { cut.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    companion object {
        const val MAX_SIDE = 1600
    }
}
