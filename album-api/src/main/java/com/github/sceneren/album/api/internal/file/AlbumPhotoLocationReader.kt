package com.github.sceneren.album.api.internal.file

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.UriMatcher
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.IOException

internal object AlbumPhotoLocationReader {
    // Picker URIs may also have the "media" authority. Only ordinary MediaStore rows
    // can be reopened with requireOriginal. A picker URI keeps its own sharing grant.
    private val mediaStoreRows = UriMatcher(UriMatcher.NO_MATCH).apply {
        addURI(MediaStore.AUTHORITY, "*/images/media/#", 1)
        addURI(MediaStore.AUTHORITY, "*/file/#", 1)
    }

    fun read(context: Context, uri: Uri): DoubleArray? {
        val resolver = context.contentResolver
        val original = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            uri.scheme == ContentResolver.SCHEME_CONTENT && mediaStoreRows.match(uri) != UriMatcher.NO_MATCH &&
            context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
        ) {
            readExif(resolver, MediaStore.setRequireOriginal(uri))
        } else null
        val exif = original ?: readExif(resolver, uri)
        return exif?.latLong?.takeIf { (latitude, longitude) ->
            latitude in -90.0..90.0 && longitude in -180.0..180.0
        }
    }

    private fun readExif(resolver: ContentResolver, uri: Uri): ExifInterface? = try {
        resolver.openInputStream(uri)?.use { ExifInterface(it) }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: UnsupportedOperationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
