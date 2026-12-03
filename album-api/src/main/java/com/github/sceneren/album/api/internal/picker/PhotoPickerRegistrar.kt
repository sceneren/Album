package com.github.sceneren.album.api.internal.picker

import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import com.github.sceneren.album.api.AlbumMediaFilter
import com.github.sceneren.album.api.AlbumPhotoPickerContracts
import com.github.sceneren.album.api.AlbumPhotoPickerLauncher
import com.github.sceneren.album.api.PhotoPickResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 负责 `PhotoPickerRegistrar` 相关的数据与行为。 */
internal class PhotoPickerRegistrar(
    private val processor: PhotoPickerResultProcessor,
    private val applicationScope: CoroutineScope,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) : PickerRegistrar {
    /** 创建或准备 `register` 对应的对象。 */
    override fun register(
        activity: ComponentActivity,
        mediaFilter: AlbumMediaFilter,
        maxSelectionCount: Int?,
        requestPhotoLocation: Boolean,
        onResult: (PhotoPickResult) -> Unit,
    ): AlbumPhotoPickerLauncher {
        val lifecycle = activity.lifecycle
        check(lifecycle.currentState != Lifecycle.State.DESTROYED) {
            "Photo Picker cannot be registered for a destroyed Activity"
        }
        check(!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            "Photo Picker must be registered before the Activity is STARTED"
        }

        val pickerContract = PhotoPickerContractFactory.create(maxSelectionCount)
        val request = AlbumPhotoPickerContracts.createRequest(mediaFilter)
        val launchPicker: () -> Unit = when (pickerContract) {
            PickerContract.Single -> {
                val launcher = activity.registerForActivityResult(
                    AlbumPhotoPickerContracts.single(requestPhotoLocation),
                ) { uri ->
                    processResult(
                        activity = activity,
                        uris = uri?.let(::listOf).orEmpty(),
                        mediaFilter = mediaFilter,
                        maxSelectionCount = maxSelectionCount,
                        onResult = onResult,
                    )
                }
                ({ launcher.launch(request) })
            }

            PickerContract.MultipleDefault -> {
                val launcher = activity.registerForActivityResult(
                    AlbumPhotoPickerContracts.multiple(requestPhotoLocation),
                ) { uris ->
                    processResult(activity, uris, mediaFilter, maxSelectionCount, onResult)
                }
                ({ launcher.launch(request) })
            }

            is PickerContract.Multiple -> {
                val launcher = activity.registerForActivityResult(
                    AlbumPhotoPickerContracts.multiple(requestPhotoLocation, pickerContract.maxItems),
                ) { uris ->
                    processResult(activity, uris, mediaFilter, maxSelectionCount, onResult)
                }
                ({ launcher.launch(request) })
            }
        }

        return object : AlbumPhotoPickerLauncher {
            override val mediaFilter: AlbumMediaFilter = mediaFilter

            /** 执行 `launch` 方法定义的处理。 */
            override fun launch() = launchPicker()
        }
    }

    /** 执行 `processResult` 方法定义的处理。 */
    private fun processResult(
        activity: ComponentActivity,
        uris: List<android.net.Uri>,
        mediaFilter: AlbumMediaFilter,
        maxSelectionCount: Int?,
        onResult: (PhotoPickResult) -> Unit,
    ) {
        applicationScope.launch {
            val result = processor.process(uris, mediaFilter, maxSelectionCount)
            withContext(mainDispatcher) {
                if (activity.lifecycle.currentState != Lifecycle.State.DESTROYED) {
                    onResult(result)
                }
            }
        }
    }
}
