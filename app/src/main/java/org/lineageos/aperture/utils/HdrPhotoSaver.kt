/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.content.ContentValues
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.lineageos.opcamera.processing.PlaneProbe

internal data class HdrPlanarOutput(
    val width: Int,
    val height: Int,
    val y: ByteArray,
    val u: ByteArray,
    val v: ByteArray,
)

internal data class HdrSaveMetadata(
    val timestamp: Long,
    val orientationDegrees: Int,
    val frontMirror: Boolean,
    val iso: Int,
    val exposureTimeNs: Long,
    val jpegQuality: Int = 95,
    val location: android.location.Location? = null,
)

internal class HdrPhotoSaver(
    private val context: Context,
) {
    inner class PendingHdrPhoto internal constructor(
        private val temp: File,
        private val metadata: HdrSaveMetadata,
    ) : AutoCloseable {
        private var insertedUri: Uri? = null
        private var published = false
        private var discarded = false

        /** Writes the JPEG while the MediaStore row remains pending. */
        fun publish(): Uri {
            check(!discarded && !published) { "HDR photo already finished" }
            val resolver = context.contentResolver
            val values = StorageUtils.getPhotoContentValues(
                mimeType = "image/jpeg",
                timestamp = metadata.timestamp,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values,
            ) ?: error("MediaStore insert failed")
            insertedUri = uri
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    temp.inputStream().use { input -> input.copyTo(out) }
                } ?: error("MediaStore output stream unavailable")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val done = ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    }
                    val updated = resolver.update(uri, done, null, null)
                    check(updated == 1) { "HDR MediaStore publication failed" }
                }
                published = true
                temp.delete()
                return uri
            } catch (error: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                insertedUri = null
                throw error
            }
        }

        fun discard() {
            if (published || discarded) return
            discarded = true
            runCatching { temp.delete() }
            insertedUri?.let { uri ->
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
            insertedUri = null
        }

        override fun close() = discard()
    }

    fun prepare(output: HdrPlanarOutput, metadata: HdrSaveMetadata): PendingHdrPhoto {
        require(output.width > 0 && output.height > 0)
        val yBytes = output.width * output.height
        val uvBytes = yBytes / 4
        require(
            output.y.size == yBytes &&
                output.u.size == uvBytes &&
                output.v.size == uvBytes
        )
        val nv21 = ByteArray(yBytes + uvBytes * 2)
        System.arraycopy(output.y, 0, nv21, 0, yBytes)
        var uIndex = 0
        var vIndex = 0
        var dst = yBytes
        while (uIndex < uvBytes && vIndex < uvBytes) {
            nv21[dst++] = output.v[vIndex++]
            nv21[dst++] = output.u[uIndex++]
        }
        val nv21Y = PlaneProbe.sample(nv21, 0, yBytes)
        val nv21Uv = PlaneProbe.sample(nv21, yBytes, uvBytes * 2)
        Log.i(
            "HdrPhotoSaver",
            "nv21 y=[${nv21Y.describe()}] uv=[${nv21Uv.describe()}]",
        )
        if (!PlaneProbe.hasEvidence(nv21Y)) {
            error("HDR output Y plane is empty: ${nv21Y.describe()}")
        }
        val temp = File.createTempFile("aperture-hdr-", ".jpg", context.cacheDir)
        try {
            FileOutputStream(temp).use { stream ->
                val image = YuvImage(
                    nv21,
                    ImageFormat.NV21,
                    output.width,
                    output.height,
                    null,
                )
                if (!image.compressToJpeg(
                        Rect(0, 0, output.width, output.height),
                        metadata.jpegQuality.coerceIn(1, 100),
                        stream,
                    )
                ) {
                    error("JPEG encoding failed")
                }
            }
            val exif = ExifInterface(temp.absolutePath)
            exif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                exifOrientation(metadata.orientationDegrees, metadata.frontMirror)
                    .toString(),
            )
            exif.setAttribute(
                ExifInterface.TAG_DATETIME,
                SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
                    .format(Date(metadata.timestamp)),
            )
            if (metadata.iso > 0) {
                exif.setAttribute(
                    ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
                    metadata.iso.toString(),
                )
            }
            if (metadata.exposureTimeNs > 0L) {
                val seconds = metadata.exposureTimeNs / 1_000_000_000.0
                exif.setAttribute(
                    ExifInterface.TAG_EXPOSURE_TIME,
                    if (seconds < 1.0 && seconds > 0.0) {
                        "1/${(1.0 / seconds).toInt().coerceAtLeast(1)}"
                    } else {
                        String.format(Locale.US, "%.4f", seconds)
                    },
                )
            }
            exif.setAttribute(ExifInterface.TAG_MAKE, "OnePlus")
            exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL ?: "Unknown")
            metadata.location?.let { location ->
                exif.setLatLong(location.latitude, location.longitude)
            }
            exif.saveAttributes()
            return PendingHdrPhoto(temp, metadata)
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    private fun exifOrientation(degrees: Int, mirror: Boolean): Int {
        val normalized = ((degrees % 360) + 360) % 360
        val base = when (normalized) {
            in 45..134 -> ExifInterface.ORIENTATION_ROTATE_90
            in 135..224 -> ExifInterface.ORIENTATION_ROTATE_180
            in 225..314 -> ExifInterface.ORIENTATION_ROTATE_270
            else -> ExifInterface.ORIENTATION_NORMAL
        }
        if (!mirror) return base
        return when (base) {
            ExifInterface.ORIENTATION_NORMAL -> ExifInterface.ORIENTATION_FLIP_HORIZONTAL
            ExifInterface.ORIENTATION_ROTATE_90 -> ExifInterface.ORIENTATION_TRANSPOSE
            ExifInterface.ORIENTATION_ROTATE_180 -> ExifInterface.ORIENTATION_FLIP_VERTICAL
            else -> ExifInterface.ORIENTATION_TRANSVERSE
        }
    }
}
