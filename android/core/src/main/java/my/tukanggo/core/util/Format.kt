package my.tukanggo.core.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

fun rm(v: Double): String =
    if (v == Math.floor(v)) "RM ${v.toLong()}" else "RM " + "%.2f".format(Locale.US, v)

private fun parse(iso: String?): OffsetDateTime? = iso?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }

fun timeAgo(iso: String?): String {
    val t = parse(iso) ?: return ""
    val d = Duration.between(t, OffsetDateTime.now())
    return when {
        d.seconds < 60 -> "just now"
        d.toMinutes() < 60 -> "${d.toMinutes()} min ago"
        d.toHours() < 24 -> "${d.toHours()} h ago"
        d.toDays() < 7 -> "${d.toDays()} d ago"
        else -> shortDate(iso)
    }
}

fun shortDate(iso: String?): String =
    parse(iso)?.atZoneSameInstant(ZoneId.systemDefault())
        ?.format(DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.getDefault())) ?: ""

fun clockTime(iso: String?): String =
    parse(iso)?.atZoneSameInstant(ZoneId.systemDefault())
        ?.format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())) ?: ""

fun firstName(full: String?): String = full?.trim()?.split(" ")?.firstOrNull()?.ifBlank { null } ?: "Worker"

/** A new empty file + content Uri for the camera to write into (needs the FileProvider in the app manifest). */
fun newPhotoUri(ctx: Context): Uri {
    val dir = File(ctx.cacheDir, "photos").apply { mkdirs() }
    val file = File(dir, "photo_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
}

/** Loads a photo, scales it to at most [maxSide] px and returns JPEG bytes (keeps uploads small). */
suspend fun compressPhoto(ctx: Context, uri: Uri, maxSide: Int = 1600): ByteArray = withContext(Dispatchers.IO) {
    val resolver = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / sample > maxSide * 2) sample *= 2
    val bmp = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: error("Could not read the photo")
    val scale = maxSide.toFloat() / max(bmp.width, bmp.height)
    val out = if (scale < 1f) {
        Bitmap.createScaledBitmap(bmp, (bmp.width * scale).roundToInt(), (bmp.height * scale).roundToInt(), true)
    } else bmp
    ByteArrayOutputStream().use { stream ->
        out.compress(Bitmap.CompressFormat.JPEG, 82, stream)
        stream.toByteArray()
    }
}
