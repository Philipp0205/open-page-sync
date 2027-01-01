package org.openpagesync.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.googlecode.tesseract.android.TessBaseAPI
import org.openpagesync.matcher.OcrLine
import org.openpagesync.matcher.OcrPage
import org.openpagesync.matcher.OcrWord

/** Turns a page image into text lines with boxes. Kept small so the engine can be swapped later. */
interface OcrEngine {
    fun recognize(image: Bitmap, language: Language): OcrPage
}

/** On-device Tesseract through Tesseract4Android. The traineddata comes from [TessDataManager]. */
class TesseractOcr(private val data: TessDataManager) : OcrEngine {
    override fun recognize(image: Bitmap, language: Language): OcrPage {
        val lang = TessLanguages.forBook(language)
        check(data.isPresent(lang)) { "OCR data for $lang is missing" }
        val api = TessBaseAPI()
        try {
            check(api.init(data.dataPath.absolutePath, lang)) { "cannot start OCR" }
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            api.setImage(image)
            api.getUTF8Text() // runs the recognition
            val lines = ArrayList<OcrLine>()
            val it = api.resultIterator
            if (it != null) {
                it.begin()
                var block = -1
                do {
                    if (it.isAtBeginningOf(TessBaseAPI.PageIteratorLevel.RIL_BLOCK)) block++
                    val text = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)?.trim().orEmpty()
                    val box = it.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                    if (text.isNotEmpty()) lines.add(OcrLine(maxOf(block, 0), box.left, box.top, box.width(), box.height(), text))
                } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE))
                it.delete()
            }
            val words = ArrayList<OcrWord>()
            val wordIt = api.resultIterator
            if (wordIt != null) {
                wordIt.begin()
                do {
                    val text = wordIt.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim().orEmpty()
                    val box = wordIt.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                    if (text.isNotEmpty()) words.add(OcrWord(box.left, box.top, box.width(), box.height(), text))
                } while (wordIt.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
                wordIt.delete()
            }
            return OcrPage(image.width, image.height, lines, words)
        } finally {
            api.recycle()
        }
    }
}

/** Loads a photo or screenshot for OCR: downscaled, upright. */
object ImagePrep {
    /** Longest edge we feed to OCR. A page photographed from a phone is far larger than tesseract needs. */
    const val MAX_EDGE = 2400

    /** Power-of-two decode sample size that keeps the longest edge at or above [maxEdge] (never below it). */
    fun sampleSize(width: Int, height: Int, maxEdge: Int = MAX_EDGE): Int {
        var s = 1
        val longest = maxOf(width, height)
        while (longest / (s * 2) >= maxEdge) s *= 2
        return s
    }

    /** Size after scaling so the longest edge is at most [maxEdge]; smaller images are left alone. */
    fun scaledSize(width: Int, height: Int, maxEdge: Int = MAX_EDGE): Pair<Int, Int> {
        val longest = maxOf(width, height)
        if (longest <= maxEdge) return width to height
        val f = maxEdge.toDouble() / longest
        return maxOf(1, (width * f).toInt()) to maxOf(1, (height * f).toInt())
    }

    /** Clockwise degrees to rotate a bitmap so an image with this EXIF orientation is upright. */
    fun rotationDegrees(exifOrientation: Int): Int = when (exifOrientation) {
        ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
        ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180
        ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
        else -> 0
    }

    fun load(context: Context, uri: Uri): Bitmap {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "cannot read this image" }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IllegalArgumentException("cannot read this image")
        val orientation = try {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) { ExifInterface.ORIENTATION_NORMAL }
        val (w, h) = scaledSize(decoded.width, decoded.height)
        val matrix = Matrix()
        if (w != decoded.width) matrix.postScale(w.toFloat() / decoded.width, h.toFloat() / decoded.height)
        matrix.postRotate(rotationDegrees(orientation).toFloat())
        if (matrix.isIdentity) return decoded
        val out = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (out !== decoded) decoded.recycle()
        return out
    }
}
