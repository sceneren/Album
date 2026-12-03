package com.github.sceneren.album.api

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia

/** View、Compose 和数据 API 共用的系统 Photo Picker 请求与合约。 */
object AlbumPhotoPickerContracts {
    /** 按当前相册筛选类型创建系统选图请求。 */
    fun createRequest(filter: AlbumMediaFilter): PickVisualMediaRequest {
        val type = when (filter) {
            AlbumMediaFilter.IMAGES -> PickVisualMedia.ImageOnly
            AlbumMediaFilter.VIDEOS -> PickVisualMedia.VideoOnly
            AlbumMediaFilter.IMAGES_AND_VIDEOS -> PickVisualMedia.ImageAndVideo
        }
        return PickVisualMediaRequest.Builder().setMediaType(type).build()
    }

    /** 保留平台对多选数量的限制，按需向能分享拍摄地点的选择器提出请求。 */
    fun multiple(
        requestPhotoLocation: Boolean = false,
        maxItems: Int? = null,
    ): ActivityResultContract<PickVisualMediaRequest, List<Uri>> {
        val contract = if (maxItems == null) PickMultipleVisualMedia() else PickMultipleVisualMedia(maxItems)
        return withPhotoLocation(contract, requestPhotoLocation)
    }

    internal fun single(requestPhotoLocation: Boolean): ActivityResultContract<PickVisualMediaRequest, Uri?> =
        withPhotoLocation(PickVisualMedia(), requestPhotoLocation)

    // Public intent keys used by MediaStore (SDK 37.1) and AndroidX photopicker-activity.
    // Keep the existing Activity contracts and the library's compileSdk 37.0 compatibility.
    private const val REQUEST_LOCATION = "android.provider.extra.REQUEST_LOCATION_METADATA_ACCESS"
    private const val FALLBACK_REQUEST_LOCATION =
        "androidx.activity.result.contract.extra.PICK_IMAGES_REQUEST_LOCATION_METADATA_ACCESS"

    private fun <O> withPhotoLocation(
        delegate: ActivityResultContract<PickVisualMediaRequest, O>,
        enabled: Boolean,
    ): ActivityResultContract<PickVisualMediaRequest, O> {
        if (!enabled) return delegate
        return object : ActivityResultContract<PickVisualMediaRequest, O>() {
            override fun createIntent(context: Context, input: PickVisualMediaRequest): Intent {
                val intent = delegate.createIntent(context, input)
                val type = input.mediaType
                if (type == PickVisualMedia.VideoOnly ||
                    (type is PickVisualMedia.SingleMimeType && !type.mimeType.startsWith("image/", ignoreCase = true))
                ) return intent

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    intent.action == MediaStore.ACTION_PICK_IMAGES &&
                    SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= 23
                ) {
                    intent.putExtra(REQUEST_LOCATION, true)
                } else if (intent.action == PickVisualMedia.ACTION_SYSTEM_FALLBACK_PICK_IMAGES) {
                    intent.putExtra(FALLBACK_REQUEST_LOCATION, true)
                }
                return intent
            }

            override fun parseResult(resultCode: Int, intent: Intent?): O = delegate.parseResult(resultCode, intent)

            override fun getSynchronousResult(context: Context, input: PickVisualMediaRequest) =
                delegate.getSynchronousResult(context, input)
        }
    }
}
