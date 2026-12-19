package ci.aidibi.masarif

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/** Photos and voice notes kept with a movement. They live in the app's own folder, one file each. */
object Media {
    const val IMAGE = 0
    const val AUDIO = 1
    const val PDF = 2
    private var n = 0

    fun newName(ext: String): String = "a" + System.currentTimeMillis() + "_" + (n++) + "." + ext

    /**
     * Copies a picture into the app's folder as a JPEG of at most 1800 px on its long side, upright:
     * an invoice stays readable and a day of photos stays small enough to send. Returns the new file's name, or null.
     */
    fun importImage(ctx: Context, open: () -> InputStream?): String? {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val first = open() ?: return null
            first.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1800) sample *= 2
            var bmp = open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
            val turn = try {
                open()?.use { s ->
                    when (ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f
                    }
                } ?: 0f
            } catch (e: Exception) { 0f }
            val long = Math.max(bmp.width, bmp.height)
            val scale = if (long > 1800) 1800f / long else 1f
            if (turn != 0f || scale != 1f) {
                val m = Matrix().apply { postScale(scale, scale); postRotate(turn) }
                val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (out != bmp) { bmp.recycle(); bmp = out }
            }
            val name = newName("jpg")
            FileOutputStream(File(Db.attDir(ctx), name)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            bmp.recycle()
            return name
        } catch (e: Exception) {
            return null
        } catch (e: OutOfMemoryError) {
            return null
        }
    }

    fun importImage(ctx: Context, uri: Uri): String? = importImage(ctx) { ctx.contentResolver.openInputStream(uri) }
    fun importImage(ctx: Context, file: File): String? = importImage(ctx) { if (file.exists()) file.inputStream() else null }

    fun delete(ctx: Context, name: String) { File(Db.attDir(ctx), name).delete() }
    fun label(kind: Int, index: Int): String = (when (kind) { AUDIO -> "🎙 " + L("Voice note ", "تسجيل صوتي "); PDF -> "📄 " + L("Receipt ", "وصل "); else -> "🖼 " + L("Photo ", "صورة ") }) + index
}
