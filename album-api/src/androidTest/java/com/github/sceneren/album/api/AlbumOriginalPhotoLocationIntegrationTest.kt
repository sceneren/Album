package com.github.sceneren.album.api

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlbumOriginalPhotoLocationIntegrationTest {
    @Test fun originalUriSuppliesCoordinatesAcrossCompressionModes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val api = AlbumApi.create(context)
        val client = api.createPickerClient(context)
        val modes = listOf(
            AlbumCompressionConfig() to AlbumCompressionStatus.DISABLED,
            AlbumCompressionConfig(enabled = true) to AlbumCompressionStatus.SKIPPED_SIZE,
            AlbumCompressionConfig(enabled = true, skipAtOrBelowKb = 0) to AlbumCompressionStatus.COMPRESSED,
        )
        for ((compression, expectedStatus) in modes) {
            val config = AlbumPickerConfig(AlbumMediaFilter.IMAGES, 1, compression = compression, requestPhotoLocation = true)
            val session = client.openSessionAsync(config)
            val original = client.prepareCamera(session.sessionId, AlbumMediaType.IMAGE).getOrThrow().uri
            try {
                writeTaggedJpeg(resolver, original)
                client.completeCamera(session.sessionId, true).getOrThrow()
                val result = client.confirm(session.sessionId).getOrThrow()
                val item = result.items.single()
                try {
                    assertEquals(expectedStatus, item.compressionStatus)
                    assertEquals(original, item.originalUri)
                    assertArrayEquals(doubleArrayOf(-33.875, 120.625), api.readPhotoLatLong(context, item), 1e-6)
                    val source = requireNotNull(resolver.openInputStream(item.originalUri)).use { ExifInterface(it) }
                    assertEquals("Test camera", source.getAttribute(ExifInterface.TAG_MODEL))
                    assertEquals("2024:02:29 23:59:58", source.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))

                    if (expectedStatus == AlbumCompressionStatus.COMPRESSED) {
                        assertNotEquals(original, item.resultUri)
                        val output = requireNotNull(resolver.openInputStream(item.resultUri)).use { ExifInterface(it) }
                        assertNull(output.latLong)
                        assertNull(output.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
                        assertNull(output.getAttribute(ExifInterface.TAG_MODEL))
                        assertEquals(0, output.rotationDegrees)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        requireNotNull(resolver.openInputStream(item.resultUri)).use { BitmapFactory.decodeStream(it, null, bounds) }
                        assertEquals(32, bounds.outWidth)
                        assertEquals(64, bounds.outHeight)
                    } else {
                        assertEquals(original, item.resultUri)
                    }
                } finally {
                    api.releaseGeneratedMedia(context, result).getOrThrow()
                    if (item.resultUri != original) api.deleteGeneratedMedia(context, item.resultUri).getOrThrow()
                }
            } finally {
                client.cancel(session.sessionId)
                api.deleteGeneratedMedia(context, original).getOrThrow()
            }
        }
    }

    private fun writeTaggedJpeg(resolver: ContentResolver, uri: Uri) {
        val bitmap = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        } finally {
            bitmap.recycle()
        }
        requireNotNull(resolver.openFileDescriptor(uri, "rw")).use { fd ->
            ExifInterface(fd.fileDescriptor).apply {
                setLatLong(-33.875, 120.625)
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2024:02:29 23:59:58")
                setAttribute(ExifInterface.TAG_MODEL, "Test camera")
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
        }
    }
}
