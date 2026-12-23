package com.example.filemanager

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream

/** Converte imagens entre JPEG, PNG e WebP, com redução de tamanho opcional. */
internal object ImageConvert {
    enum class Format(val label: String, val extension: String) {
        JPEG("JPEG", "jpg"),
        PNG("PNG", "png"),
        WEBP("WebP", "webp")
    }

    fun convert(src: File, dest: File, format: Format, quality: Int, maxSide: Int) {
        var ok = false
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(src.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Formato de imagem não suportado")
            var sample = 1
            if (maxSide > 0) {
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = BitmapFactory.decodeFile(src.absolutePath, options) ?: error("Não consegui abrir a imagem")

            val rotation = runCatching {
                when (ExifInterface(src.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }.getOrDefault(0f)
            val longest = maxOf(bmp.width, bmp.height)
            val scale = if (maxSide > 0 && longest > maxSide) maxSide.toFloat() / longest else 1f
            if (rotation != 0f || scale != 1f) {
                val m = Matrix()
                if (scale != 1f) m.postScale(scale, scale)
                if (rotation != 0f) m.postRotate(rotation)
                val scaled = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (scaled !== bmp) bmp.recycle()
                bmp = scaled
            }
            if (format == Format.JPEG && bmp.hasAlpha()) {
                // JPEG não guarda transparência: põe a imagem sobre fundo branco
                val flat = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(flat)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(bmp, 0f, 0f, null)
                bmp.recycle()
                bmp = flat
            }
            val compress = when (format) {
                Format.JPEG -> Bitmap.CompressFormat.JPEG
                Format.PNG -> Bitmap.CompressFormat.PNG
                Format.WEBP -> if (Build.VERSION.SDK_INT >= 30) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
            }
            FileOutputStream(dest).use { os ->
                if (!bmp.compress(compress, quality.coerceIn(1, 100), os)) error("Não consegui gravar a imagem")
            }
            bmp.recycle()
            ok = true
        } finally {
            if (!ok) dest.delete()
        }
    }
}
