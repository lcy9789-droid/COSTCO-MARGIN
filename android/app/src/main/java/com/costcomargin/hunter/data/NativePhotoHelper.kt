package com.costcomargin.hunter.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.costcomargin.hunter.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

/**
 * 안드로이드 네이티브 사진 가공(1:1 정사각형 크롭·배지)·갤러리 저장·당근마켓 앱 직접 공유 도우미.
 * 브라우저 CORS 한계 없이 네이버·코스트코·주간코코 이미지를 폰에서 직접 내려받아 처리함.
 */
object NativePhotoHelper {

    private const val SQUARE_SIZE = 1080
    private const val DAANGN_PACKAGE = "com.towneers.www"

    fun copyToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun sanitizeFileBase(name: String): String {
        val cleaned = name.replace(Regex("""[^\w가-힣-]+"""), "_")
            .replace(Regex("""_+"""), "_")
            .trim('_')
            .take(32)
        return cleaned.ifBlank { "costco_item" }
    }

    fun createCameraTempUri(context: Context): Uri {
        val dir = File(context.cacheDir, "camera_photos").apply { mkdirs() }
        val file = File(dir, "cam_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private fun decodeUriBitmap(context: Context, uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val maxDim = maxOf(w, h)
                    if (maxDim > 2200) {
                        val scale = 2200f / maxDim
                        decoder.setTargetSize((w * scale).toInt(), (h * scale).toInt())
                    }
                }
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun renderSquareJpeg(srcBitmap: Bitmap, fitContain: Boolean, addBadge: Boolean): ByteArray {
        val out = Bitmap.createBitmap(SQUARE_SIZE, SQUARE_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)

        val iw = srcBitmap.width.toFloat()
        val ih = srcBitmap.height.toFloat()
        if (iw > 0f && ih > 0f) {
            if (fitContain) {
                val scale = min(SQUARE_SIZE / iw, SQUARE_SIZE / ih)
                val dw = iw * scale
                val dh = ih * scale
                val left = (SQUARE_SIZE - dw) / 2f
                val top = (SQUARE_SIZE - dh) / 2f
                val destRect = RectF(left, top, left + dw, top + dh)
                canvas.drawBitmap(srcBitmap, null, destRect, Paint(Paint.FILTER_BITMAP_FLAG))
            } else {
                val side = min(srcBitmap.width, srcBitmap.height)
                val sx = (srcBitmap.width - side) / 2
                val sy = (srcBitmap.height - side) / 2
                val srcRect = android.graphics.Rect(sx, sy, sx + side, sy + side)
                val destRect = RectF(0f, 0f, SQUARE_SIZE.toFloat(), SQUARE_SIZE.toFloat())
                canvas.drawBitmap(srcBitmap, srcRect, destRect, Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }

        if (addBadge) {
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(235, 255, 111, 15)
            }
            val rect = RectF(36f, 36f, 336f, 100f)
            canvas.drawRoundRect(rect, 32f, 32f, pillPaint)

            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 31f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val fm = textPaint.fontMetrics
            val baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f
            canvas.drawText("✨ 미개봉 새상품", 60f, baseline, textPaint)
        }

        val baos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 92, baos)
        if (out != srcBitmap) out.recycle()
        return baos.toByteArray()
    }

    suspend fun prepareLocalUriAsSquareCacheFile(
        context: Context,
        uri: Uri,
        fileName: String,
        addBadge: Boolean,
    ): File? = withContext(Dispatchers.IO) {
        val bmp = decodeUriBitmap(context, uri) ?: return@withContext null
        val bytes = renderSquareJpeg(bmp, fitContain = false, addBadge = addBadge)
        bmp.recycle()
        val dir = File(context.cacheDir, "shared_photos").apply { mkdirs() }
        val file = File(dir, fileName)
        FileOutputStream(file).use { it.write(bytes) }
        file
    }

    suspend fun downloadRemoteUrlAsSquareCacheFile(
        context: Context,
        imageUrl: String,
        fileName: String,
        addBadge: Boolean,
    ): File? = withContext(Dispatchers.IO) {
        val bytesRaw = HttpClients.fetchBytes(imageUrl).getOrNull() ?: return@withContext null
        val bmp = BitmapFactory.decodeByteArray(bytesRaw, 0, bytesRaw.size) ?: return@withContext null
        val bytes = renderSquareJpeg(bmp, fitContain = true, addBadge = addBadge)
        bmp.recycle()
        val dir = File(context.cacheDir, "shared_photos").apply { mkdirs() }
        val file = File(dir, fileName)
        FileOutputStream(file).use { it.write(bytes) }
        file
    }

    suspend fun saveFileToGallery(context: Context, file: File): Boolean = withContext(Dispatchers.IO) {
        val bytes = try {
            file.readBytes()
        } catch (_: Exception) {
            return@withContext false
        }
        saveJpegBytesToGallery(context, bytes, file.name)
    }

    fun saveJpegBytesToGallery(context: Context, jpegBytes: ByteArray, fileName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CostcoMargin")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return false
                resolver.openOutputStream(uri)?.use { it.write(jpegBytes) }
                cv.clear()
                cv.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, cv, null, null)
                true
            } else {
                @Suppress("DEPRECATION")
                val picDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "CostcoMargin",
                ).apply { mkdirs() }
                val outFile = File(picDir, fileName)
                FileOutputStream(outFile).use { it.write(jpegBytes) }
                MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf("image/jpeg"), null)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun sharePhotosAndTextToDaangn(
        context: Context,
        files: List<File>,
        fullText: String,
        preferDaangnDirect: Boolean = true,
    ): Boolean {
        copyToClipboard(context, "당근 판매글", fullText)
        if (files.isEmpty()) return false

        val uris = ArrayList<Uri>(files.size)
        for (f in files) {
            uris.add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f))
        }

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uris.first())
                putExtra(Intent.EXTRA_TEXT, fullText)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/jpeg"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_TEXT, fullText)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        // 당근 앱이 설치돼 있고 직접 공유를 원하면 당근 공유 대상 우선 실행
        if (preferDaangnDirect && isDaangnInstalled(context)) {
            val directIntent = Intent(intent).setPackage(DAANGN_PACKAGE)
            if (directIntent.resolveActivity(context.packageManager) != null) {
                try {
                    context.startActivity(directIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return true
                } catch (_: Exception) {
                }
            }
        }

        return try {
            val chooser = Intent.createChooser(intent, "당근마켓으로 사진·판매글 공유")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun isDaangnInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(DAANGN_PACKAGE, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openDaangnAppOrWeb(context: Context) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(DAANGN_PACKAGE)
        if (launchIntent != null) {
            try {
                context.startActivity(launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {
            }
        }
        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.daangn.com/kr/buy-sell/"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(webIntent)
        } catch (_: Exception) {
        }
    }

    fun openExternalUrl(context: Context, url: String) {
        if (url.isBlank()) return
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }
}
