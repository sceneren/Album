package com.github.sceneren.photopicker

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.github.sceneren.album.api.AlbumCompressionStatus
import com.github.sceneren.album.api.AlbumMediaFilter
import com.github.sceneren.album.api.AlbumMediaType
import com.github.sceneren.album.api.AlbumPickerResult
import com.github.sceneren.album.api.AlbumPickerResultItem
import com.github.sceneren.photopicker.ui.theme.AlbumTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 验证 `AlbumScreenTest` 覆盖的行为。 */
class AlbumScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test fun displaysLongitudeThenLatitudeOnlyForOptedInPhotoResults() {
        val original = Uri.parse("content://photos/1")
        val image = AlbumPickerResultItem(original, Uri.parse("content://compressed/1"), AlbumMediaType.IMAGE, AlbumCompressionStatus.COMPRESSED)
        val untagged = image.copy(originalUri = Uri.parse("content://photos/2"), resultUri = Uri.parse("content://compressed/2"))
        val video = image.copy(originalUri = Uri.parse("content://videos/3"), mediaType = AlbumMediaType.VIDEO)
        val media = AlbumPickerResult(listOf(image, untagged, video))
        var selection by mutableStateOf(DemoPickerResult(media, false))
        var enabled by mutableStateOf(true)
        var shareLocation = true
        val reads = mutableListOf<Uri>()
        composeRule.setContent {
            Column {
                DemoPickerResults(selection, enabled) { item ->
                    reads.add(item.originalUri)
                    if (shareLocation && item.originalUri == original) doubleArrayOf(-33.875, 120.625) else null
                }
            }
        }
        composeRule.onAllNodesWithText("经纬度：", substring = true).assertCountEquals(0)
        composeRule.runOnIdle {
            assertEquals(emptyList<Uri>(), reads)
            selection = DemoPickerResult(media, true)
        }
        composeRule.onNodeWithText("经纬度：120.625000,-33.875000").assertExists()
        composeRule.onNodeWithText("经纬度：未获取到").assertExists()
        composeRule.runOnIdle {
            assertEquals(listOf(original, untagged.originalUri), reads)
            shareLocation = false
            selection = DemoPickerResult(media, true)
        }
        composeRule.onAllNodesWithText("经纬度：未获取到").assertCountEquals(2)
        composeRule.onNodeWithText("经纬度：120.625000,-33.875000").assertDoesNotExist()
        composeRule.runOnIdle { enabled = false }
        composeRule.onAllNodesWithText("经纬度：", substring = true).assertCountEquals(0)
    }

    @Test
    /** 执行 `screenOffersAllThreeMediaFilters` 方法定义的处理。 */
    fun screenOffersAllThreeMediaFilters() {
        composeRule.setContent {
            AlbumTheme {
                DemoScreen(
                    filter = AlbumMediaFilter.IMAGES,
                    compressionEnabled = true,
                    requestPhotoLocation = false,
                    requestPermissionEnable = true,
                    cameraEnable = true,
                    result = null,
                    readPhotoLatLong = { null },
                    onFilter = {},
                    onCompression = {},
                    onPhotoLocation = {},
                    onRequestPermission = {},
                    onCamera = {},
                    onOpenView = {},
                    onOpenCompose = {},
                    onOpenEmbedded = {},
                )
            }
        }

        composeRule.onNodeWithText("图片").assertExists()
        composeRule.onNodeWithText("视频").assertExists()
        composeRule.onNodeWithText("图片和视频").assertExists()
        composeRule.onNodeWithText("请求照片拍摄地点").assertIsNotSelected()
    }
}
