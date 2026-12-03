package com.github.sceneren.album.api.internal.picker

import androidx.activity.result.contract.ActivityResultContracts
import com.github.sceneren.album.api.AlbumMediaFilter
import com.github.sceneren.album.api.AlbumPhotoPickerContracts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
/** 验证 `PhotoPickerContractFactoryTest` 覆盖的行为。 */
class PhotoPickerContractFactoryTest {
    @Test
    /** 验证 `oneUsesSingleAndNullUsesPlatformCappedMultiple` 所描述的场景。 */
    fun oneUsesSingleAndNullUsesPlatformCappedMultiple() {
        assertTrue(PhotoPickerContractFactory.create(1) is PickerContract.Single)
        assertTrue(PhotoPickerContractFactory.create(null) is PickerContract.MultipleDefault)
    }

    @Test
    /** 验证 `explicitMultipleKeepsLimit` 所描述的场景。 */
    fun explicitMultipleKeepsLimit() {
        assertEquals(
            PickerContract.Multiple(maxItems = 7),
            PhotoPickerContractFactory.create(7),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    /** 验证 `zeroIsRejected` 所描述的场景。 */
    fun zeroIsRejected() {
        PhotoPickerContractFactory.create(0)
    }

    @Test
    /** 验证 `filtersMapToApprovedPickerMediaTypes` 所描述的场景。 */
    fun filtersMapToApprovedPickerMediaTypes() {
        assertSame(
            ActivityResultContracts.PickVisualMedia.ImageOnly,
            AlbumPhotoPickerContracts.createRequest(AlbumMediaFilter.IMAGES).mediaType,
        )
        assertSame(
            ActivityResultContracts.PickVisualMedia.VideoOnly,
            AlbumPhotoPickerContracts.createRequest(AlbumMediaFilter.VIDEOS).mediaType,
        )
        assertSame(
            ActivityResultContracts.PickVisualMedia.ImageAndVideo,
            AlbumPhotoPickerContracts.createRequest(AlbumMediaFilter.IMAGES_AND_VIDEOS).mediaType,
        )
    }
}
