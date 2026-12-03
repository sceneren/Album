package com.github.sceneren.album.api

import android.Manifest.permission.ACCESS_MEDIA_LOCATION
import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_IMAGES
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [AlbumPhotoLocationRequestTest.PickerExtensions::class])
class AlbumPhotoLocationRequestTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val platformKey = "android.provider.extra.REQUEST_LOCATION_METADATA_ACCESS"
    private val fallbackKey = "androidx.activity.result.contract.extra.PICK_IMAGES_REQUEST_LOCATION_METADATA_ACCESS"

    @Test fun systemPickerRequestsLocationOnlyForImagesOnTExtension23OrHigher() {
        for (extension in listOf(17, 22, 23, 24)) {
            PickerExtensions.tiramisu = extension
            for (filter in AlbumMediaFilter.entries) {
                val request = AlbumPhotoPickerContracts.createRequest(filter)
                for (enabled in listOf(false, true)) {
                    val single = AlbumPhotoPickerContracts.single(enabled).createIntent(context, request)
                    val multiple = AlbumPhotoPickerContracts.multiple(enabled, 4).createIntent(context, request)
                    assertEquals(4, multiple.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, -1))
                    for (intent in listOf(single, multiple)) {
                        assertEquals(MediaStore.ACTION_PICK_IMAGES, intent.action)
                        val expected = enabled && extension >= 23 && filter != AlbumMediaFilter.VIDEOS
                        assertEquals(expected, intent.hasExtra(platformKey))
                        assertEquals(expected, intent.getBooleanExtra(platformKey, false))
                        assertFalse(intent.hasExtra(fallbackKey))
                    }
                }
            }
        }
    }

    @Test @Config(sdk = [28]) fun documentFallbackGetsNoLocationExtraAndOemPickerUsesItsOwnKey() {
        val request = AlbumPhotoPickerContracts.createRequest(AlbumMediaFilter.IMAGES)
        val contract = AlbumPhotoPickerContracts.multiple(requestPhotoLocation = true, maxItems = 3)
        val document = contract.createIntent(context, request)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, document.action)
        assertFalse(document.hasExtra(platformKey))
        assertFalse(document.hasExtra(fallbackKey))

        val action = PickVisualMedia.ACTION_SYSTEM_FALLBACK_PICK_IMAGES
        val handler = ComponentName("test.picker", "test.picker.PickerActivity")
        val packages = shadowOf(context.packageManager)
        val activity = packages.addActivityIfNotPresent(handler)
        activity.applicationInfo.flags = activity.applicationInfo.flags or ApplicationInfo.FLAG_SYSTEM
        packages.addIntentFilterForActivity(handler, IntentFilter(action).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        val fallback = contract.createIntent(context, request)
        assertEquals(action, fallback.action)
        assertTrue(fallback.getBooleanExtra(fallbackKey, false))
        assertFalse(fallback.hasExtra(platformKey))
    }

    @Test fun standaloneRegistrationPassesOptInForSingleAndMultiSelect() {
        PickerExtensions.tiramisu = 23
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val activity = controller.get()
        val api = AlbumApi.create(activity)
        val legacy = api.registerPhotoPicker(activity, AlbumMediaFilter.IMAGES, 1) {}
        val enabled = listOf(1, 4, null).map { limit ->
            api.registerPhotoPicker(activity, maxSelectionCount = limit, requestPhotoLocation = true) {}
        }
        controller.start().resume()
        try {
            legacy.launch()
            assertFalse(shadowOf(activity).nextStartedActivityForResult.intent.hasExtra(platformKey))
            for (launcher in enabled) {
                launcher.launch()
                assertTrue(shadowOf(activity).nextStartedActivityForResult.intent.getBooleanExtra(platformKey, false))
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test @Config(sdk = [28, 29, 33, 34]) fun galleryButtonAddsOnlyDeclaredAndApplicableLocationPermission() {
        val filter = AlbumMediaFilter.IMAGES
        val base = when {
            Build.VERSION.SDK_INT >= 34 -> listOf(READ_MEDIA_IMAGES, READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT == 33 -> listOf(READ_MEDIA_IMAGES)
            else -> listOf(READ_EXTERNAL_STORAGE)
        }
        val images = AlbumPickerConfig(filter, 1, requestPhotoLocation = true)
        val pkg = shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName)
        pkg.requestedPermissions = base.toTypedArray()
        assertTrue(AlbumMediaPermissionRequestFactory.areDeclaredInManifest(context, filter))
        assertEquals(base, AlbumMediaPermissionRequestFactory.create(context, images).toList())

        pkg.requestedPermissions = (base + READ_MEDIA_VIDEO + ACCESS_MEDIA_LOCATION).toTypedArray()
        val expected = if (Build.VERSION.SDK_INT >= 29) base + ACCESS_MEDIA_LOCATION else base
        assertEquals(expected, AlbumMediaPermissionRequestFactory.create(context, images).toList())
        val compressionOnly = images.copy(
            requestPhotoLocation = false, compression = AlbumCompressionConfig(enabled = true),
        )
        assertEquals(base, AlbumMediaPermissionRequestFactory.create(context, compressionOnly).toList())
        val videos = images.copy(mediaFilter = AlbumMediaFilter.VIDEOS)
        assertFalse(ACCESS_MEDIA_LOCATION in AlbumMediaPermissionRequestFactory.create(context, videos))
        val mixed = images.copy(mediaFilter = AlbumMediaFilter.IMAGES_AND_VIDEOS)
        val mixedPermissions = AlbumMediaPermissionRequestFactory.create(context, mixed)
        assertEquals(Build.VERSION.SDK_INT >= 29, ACCESS_MEDIA_LOCATION in mixedPermissions)
        assertEquals(Build.VERSION.SDK_INT >= 33, READ_MEDIA_VIDEO in mixedPermissions)
    }

    @Implements(SdkExtensions::class, minSdk = 30)
    class PickerExtensions {
        companion object {
            var tiramisu = 0

            @Implementation @JvmStatic fun getExtensionVersion(extension: Int): Int =
                if (extension == Build.VERSION_CODES.TIRAMISU) tiramisu else 0
        }
    }
}
