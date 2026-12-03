package com.github.sceneren.album.api

import android.Manifest
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlbumOriginalPhotoLocationTest {
    @Test fun readsOnlyTheAuthorizedSourceAndHonorsPickerLocationSharing() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val api = AlbumApi.create(context)
        val resolver = shadowOf(context.contentResolver)
        val file = File(context.cacheDir, "source.jpg")
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        val redacted = file.readBytes()
        ExifInterface(file).apply { setLatLong(-33.5, 120.25); saveAttributes() }
        val coords = doubleArrayOf(-33.5, 120.25)
        val storeUri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "42")
        val item = AlbumPickerResultItem(storeUri, Uri.parse("content://compressed/42"), AlbumMediaType.IMAGE, AlbumCompressionStatus.COMPRESSED)
        resolver.registerInputStreamSupplier(item.resultUri) { throw AssertionError("Coordinates belong to originalUri") }
        resolver.registerInputStreamSupplier(storeUri) { redacted.inputStream() }
        var originalReads = 0
        var available = true
        resolver.registerInputStreamSupplier(MediaStore.setRequireOriginal(storeUri)) {
            originalReads++
            if (!available) throw UnsupportedOperationException()
            file.inputStream()
        }
        shadowOf(context).denyPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        assertNull(api.readPhotoLatLong(context, item))
        assertEquals(0, originalReads)
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        assertArrayEquals(coords, api.readPhotoLatLong(context, item), 1e-6)
        available = false
        assertNull(api.readPhotoLatLong(context, item))
        assertEquals(2, originalReads)

        val pickerUri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/42")
        val picked = item.copy(originalUri = pickerUri)
        resolver.registerInputStreamSupplier(MediaStore.setRequireOriginal(pickerUri)) {
            throw AssertionError("Read the URI delivered by the picker")
        }
        resolver.registerInputStreamSupplier(pickerUri) { redacted.inputStream() }
        assertNull(api.readPhotoLatLong(context, picked))
        shadowOf(context).denyPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        resolver.registerInputStreamSupplier(pickerUri) { file.inputStream() }
        assertArrayEquals(coords, api.readPhotoLatLong(context, picked), 1e-6)
        assertNull(api.readPhotoLatLong(context, picked.copy(mediaType = AlbumMediaType.VIDEO)))
    }
}
