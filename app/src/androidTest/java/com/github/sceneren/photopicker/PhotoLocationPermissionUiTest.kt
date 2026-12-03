package com.github.sceneren.photopicker

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.github.sceneren.album.api.AlbumMediaFilter
import com.github.sceneren.album.api.AlbumPickerConfig
import com.github.sceneren.album.ui.compose.AlbumPicker
import com.github.sceneren.album.ui.compose.AlbumPickerAnimation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class PhotoLocationPermissionUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun permissionBannerRequestsPhotoLocationTogetherOnlyAfterClick() {
        val permissions = arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            Manifest.permission.ACCESS_MEDIA_LOCATION,
        )
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        // Exercise the initial denied state even when the device runner pre-grants permissions.
        val deniedContext = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                if (permission in permissions) PackageManager.PERMISSION_DENIED else super.checkPermission(permission, pid, uid)
        }
        val requests = mutableListOf<List<*>>()
        var permissionRequestCode = -1
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?) {
                check(contract is ActivityResultContracts.RequestMultiplePermissions)
                permissionRequestCode = requestCode
                requests.add((input as Array<*>).toList())
            }
        }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        compose.setContent {
            CompositionLocalProvider(LocalContext provides deniedContext, LocalActivityResultRegistryOwner provides owner) {
                AlbumPicker(
                    config = AlbumPickerConfig(AlbumMediaFilter.IMAGES, 1, requestPhotoLocation = true),
                    onResult = {}, onCancel = {}, imageLoader = { _, _ -> ColorPainter(Color.Gray) },
                    animation = AlbumPickerAnimation.None, systemBarStyle = null,
                )
            }
        }
        val banner = compose.onNodeWithText("允许访问所有照片", substring = true)
        banner.assertIsDisplayed()
        assertTrue(requests.isEmpty())
        banner.performClick()
        assertEquals(listOf(permissions.toList()), requests)
        compose.runOnIdle { registry.dispatchResult(permissionRequestCode, permissions.associateWith { false }) }
        compose.waitForIdle()
    }
}
