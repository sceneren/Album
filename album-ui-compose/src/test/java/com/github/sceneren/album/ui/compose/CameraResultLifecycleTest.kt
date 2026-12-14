package com.github.sceneren.album.ui.compose

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import com.github.sceneren.album.api.AlbumApi
import com.github.sceneren.album.api.AlbumCompressionConfig
import com.github.sceneren.album.api.AlbumMediaFilter
import com.github.sceneren.album.api.AlbumPickerConfig
import com.github.sceneren.album.api.AlbumPickerResult
import com.github.sceneren.album.api.PhotoPickResult
import com.github.sceneren.album.api.SingleSelectionFinishMode
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraResultLifecycleTest {
    @get:Rule val compose = createComposeRule()

    /** 会话在刷新前被回收时只通知一次取消，不向宿主交付空结果或等待无效的分页。 */
    @Test fun missingSessionDuringRefreshCancelsOnce() {
        val state = AlbumPickerState()
        val context = RuntimeEnvironment.getApplication()
        val sessions = context.getSharedPreferences("album_picker_sessions", android.content.Context.MODE_PRIVATE)
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
            ) = error("不应打开外部选择器")
        }
        var cancellations = 0
        show(registry, { error("失效会话不得交付选图结果") }, state, onCancel = { cancellations++ })
        compose.waitUntil(5_000) { sessions.all.isNotEmpty() }
        compose.runOnIdle {
            sessions.edit().remove(sessions.all.keys.single()).apply()
            state.refresh()
        }
        compose.waitUntil(5_000) { cancellations > 0 }
        compose.runOnIdle { state.refresh() }
        compose.waitForIdle()
        assertEquals(1, cancellations)
        assertEquals("相册选择已失效，请重新选择", ShadowToast.getTextOfLatestToast())
    }

    /** 旧刷新先判定会话失效，迟到的成功结果不能让已结束的嵌入宿主再次等待。 */
    @Test fun expiredSessionWhilePickerReadsSuccessfulResult() {
        verifyExpiredResult(failResult = false, resultFirst = false)
    }

    /** 旧刷新先退出，处理失败也不得覆盖失效提示。 */
    @Test fun expiredSessionWhilePickerReadsFailedResult() {
        verifyExpiredResult(failResult = true, resultFirst = false)
    }

    /** 结果先处理完成并等候下一次刷新，旧刷新才发现会话丢失。 */
    @Test fun expiredSessionAfterPickerQueuesRefresh() {
        verifyExpiredResult(failResult = true, resultFirst = true)
    }

    private fun verifyExpiredResult(failResult: Boolean, resultFirst: Boolean) {
        val context = RuntimeEnvironment.getApplication()
        val sessions = context.getSharedPreferences("album_picker_sessions", android.content.Context.MODE_PRIVATE)
        val oldRefresh = BlockingMediaProvider()
        val picker = BlockingPickerProvider(failResult)
        val state = AlbumPickerState()
        val messages = mutableListOf<String>()
        var cancellations = 0
        var request = -1
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
            ) {
                check(contract is ActivityResultContracts.PickMultipleVisualMedia)
                request = requestCode
            }
        }
        ShadowContentResolver.registerProviderInternal("media", oldRefresh)
        ShadowContentResolver.registerProviderInternal("picker-expiry", picker)
        if (!resultFirst) AlbumUi.setToastHandler { messages.add(it.toString()) }
        try {
            show(registry, { error("已失效的选择不应交付结果") }, state, { cancellations++ }, embedded = true)
            compose.onNodeWithText("添加更多").performClick()
            compose.waitUntil(5_000) { request != -1 }
            // 让仍在途的检查进入 MediaStore，保持阻塞直至选图处理到达指定阶段。
            compose.runOnIdle {
                shadowOf(context).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
                state.refresh()
            }
            compose.waitUntil(5_000) { oldRefresh.entered.count == 0L }
            compose.runOnIdle {
                sessions.edit().remove(sessions.all.keys.single()).apply()
                assertTrue(registry.dispatchResult(request, Activity.RESULT_OK,
                    Intent().setData(Uri.parse("content://picker-expiry/${UUID.randomUUID()}"))))
            }
            compose.waitUntil(5_000) { picker.entered.count == 0L && state.isProcessing }
            compose.onNodeWithContentDescription("正在处理所选文件").assertIsDisplayed()
            val priorToast = if (resultFirst) {
                picker.release.countDown()
                // 失败提示与发起结果刷新在同一个主线程回调，中间没有挂起点。
                compose.waitUntil(5_000) { ShadowToast.getTextOfLatestToast() == "选择失败" }
                compose.runOnIdle { requireNotNull(ShadowToast.getLatestToast()) }
            } else null
            assertEquals(0, cancellations)
            oldRefresh.release.countDown()
            compose.waitUntil(5_000) { cancellations == 1 }
            val processingAfterExit = state.isProcessing
            // 故意不移除宿主。完成迟到的读取，再次发出操作也不能重新进入已关闭的会话。
            picker.release.countDown()
            compose.waitUntil(5_000) { picker.resultRead.count == 0L }
            compose.runOnIdle { state.refresh(); state.cancel(); state.confirm() }
            compose.waitForIdle()
            val expired = context.getString(R.string.auc_session_expired)
            if (priorToast != null) {
                assertEquals(expired, ShadowToast.getTextOfLatestToast())
                assertTrue("已排队的默认失败提示必须撤销", shadowOf(priorToast).isCancelled)
                assertFalse(shadowOf(ShadowToast.getLatestToast()).isCancelled)
            } else {
                assertEquals(listOf(expired), messages)
            }
            assertFalse("退出不应等待在途 IO", processingAfterExit)
            assertFalse(state.isProcessing)
            assertFalse(state.canConfirm)
            assertEquals(1, cancellations)
            compose.onNodeWithContentDescription("正在处理所选文件").assertDoesNotExist()
        } finally {
            picker.release.countDown()
            picker.refreshRelease.countDown()
            oldRefresh.release.countDown()
            shadowOf(context).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES)
            AlbumUi.setToastHandler(null)
        }
    }

    /** 已成功确认并删除会话后，旧刷新返回不得把结果改成取消或补发失效提示。 */
    @Test fun confirmedSelectionWinsOverBlockedRefresh() {
        val context = RuntimeEnvironment.getApplication()
        val sessions = context.getSharedPreferences("album_picker_sessions", android.content.Context.MODE_PRIVATE)
        val state = AlbumPickerState()
        val results = mutableListOf<AlbumPickerResult>()
        val oldRefresh = BlockingMediaProvider()
        val uri = Uri.parse("content://picker-confirm/${UUID.randomUUID()}")
        val picker = BlockingPickerProvider(false).apply {
            attachInfo(context, ProviderInfo().apply { authority = uri.authority })
            release.countDown()
            refreshRelease.countDown()
        }
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
            ) = error("已有选择，无需外部启动")
        }
        ShadowContentResolver.registerProviderInternal("media", oldRefresh)
        ShadowContentResolver.registerProviderInternal("picker-confirm", picker)
        try {
            show(registry, { results.add(it) }, state, { error("成功确认不得变为取消") }, embedded = true)
            compose.waitUntil(5_000) { sessions.all.isNotEmpty() }
            val client = AlbumApi.create(context)
            val sessionId = sessions.all.keys.single()
            runBlocking {
                val result = client.processPhotoPickerResult(listOf(uri), AlbumMediaFilter.IMAGES) as PhotoPickResult.Selected
                val updated = client.createPickerClient(context).toggleSelection(sessionId, result.media.single()).getOrThrow()
                assertEquals(setOf(uri), updated.selectedUris)
            }
            compose.runOnIdle { state.refresh() }
            compose.waitUntil(5_000) { state.canConfirm }
            compose.runOnIdle {
                shadowOf(context).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
                state.refresh()
            }
            compose.waitUntil(5_000) { oldRefresh.entered.count == 0L }
            compose.runOnIdle { state.confirm() }
            compose.waitUntil(5_000) {
                check(ShadowToast.getTextOfLatestToast() == null) { "确认失败：${ShadowToast.getTextOfLatestToast()}" }
                results.size == 1 && sessions.all.isEmpty()
            }
            oldRefresh.release.countDown()
            compose.waitUntil(5_000) { oldRefresh.returned.count == 0L }
            compose.runOnIdle { state.cancel(); state.confirm() }
            compose.waitForIdle()
            assertEquals(uri, results.single().items.single().originalUri)
            assertFalse(state.isProcessing)
            assertFalse(state.canConfirm)
            assertFalse(ShadowToast.showedToast(context.getString(R.string.auc_session_expired)))
        } finally {
            oldRefresh.release.countDown()
            shadowOf(context).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        }
    }

    @Test fun photoPickerReturnShowsSpinnerThroughMetadataAndRefresh() {
        verifyPhotoPickerLoading(embedded = false, failResult = false)
    }

    @Test fun embeddedPhotoPickerFailureClosesSpinnerAndRestoresHostState() {
        verifyPhotoPickerLoading(embedded = true, failResult = true)
    }

    private fun verifyPhotoPickerLoading(embedded: Boolean, failResult: Boolean) {
        val provider = BlockingPickerProvider(failResult)
        ShadowContentResolver.registerProviderInternal("compose-picker-loading", provider)
        val pickerState = AlbumPickerState()
        var pickerRequestCode = -1
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?) {
                check(contract is ActivityResultContracts.PickMultipleVisualMedia)
                pickerRequestCode = requestCode
            }
        }
        try {
            show(registry, {}, pickerState, embedded = embedded)
            compose.onNodeWithContentDescription("正在处理所选文件").assertDoesNotExist()
            compose.onNodeWithText("添加更多").performClick()
            compose.waitUntil(5_000) { pickerRequestCode != -1 }
            compose.runOnIdle {
                assertTrue(registry.dispatchResult(pickerRequestCode, Activity.RESULT_OK,
                    Intent().setData(Uri.parse("content://compose-picker-loading/${UUID.randomUUID()}"))))
            }
            try {
                compose.waitUntil(5_000) { provider.entered.count == 0L && pickerState.isProcessing }
            } catch (failure: Throwable) {
                throw AssertionError("entered=${provider.entered.count}, processing=${pickerState.isProcessing}, " +
                    "toast=${ShadowToast.getTextOfLatestToast()}", failure)
            }
            compose.onNodeWithContentDescription("正在处理所选文件").assertIsDisplayed()
            provider.release.countDown()
            if (!failResult) {
                compose.waitUntil(5_000) { provider.refreshEntered.count == 0L }
                compose.onNodeWithContentDescription("正在处理所选文件").assertIsDisplayed()
                assertTrue(pickerState.isProcessing)
                provider.refreshRelease.countDown()
            }
            compose.waitUntil(5_000) {
                // Paging 在 AndroidUiDispatcher.Main 交付页面，Compose 帧时钟不会推进 Robolectric 主消息队列。
                shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MILLISECONDS)
                !pickerState.isProcessing
            }
            compose.onNodeWithContentDescription("正在处理所选文件").assertDoesNotExist()
            if (failResult) assertEquals(RuntimeEnvironment.getApplication().getString(R.string.auc_selection_failed),
                ShadowToast.getTextOfLatestToast())
        } finally {
            provider.release.countDown()
            provider.refreshRelease.countDown()
        }
    }

    @Test fun missingCameraShowsToastAndCanBeRetried() {
        val attempts = AtomicInteger()
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?) {
                attempts.incrementAndGet()
                throw ActivityNotFoundException("No camera handler")
            }
        }
        show(registry, {})
        repeat(2) { attempt ->
            compose.onNodeWithText("拍摄").performClick()
            try {
                compose.waitUntil(5_000) { attempts.get() == attempt + 1 &&
                    ShadowToast.getTextOfLatestToast() == "没有可用相机" }
            } catch (failure: Throwable) {
                throw AssertionError("Attempt=$attempt, launches=${attempts.get()}, toast=${ShadowToast.getTextOfLatestToast()}", failure)
            }
            compose.waitForIdle()
        }
        assertEquals(2, attempts.get())
    }

    @Test fun closingPickerWhileMediaRefreshIsWaitingDoesNotReadTheRemovedSession() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        val provider = BlockingMediaProvider()
        ShadowContentResolver.registerProviderInternal("media", provider)
        var cancellations = 0
        val pickerState = AlbumPickerState()
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?) {
                error("No external activity is needed for this test")
            }
        }
        try {
            show(registry, {}, pickerState, { cancellations++ })
            compose.waitUntil(5_000) { provider.entered.count == 0L }
            compose.runOnIdle { pickerState.cancel() }
            compose.waitUntil(5_000) { cancellations == 1 &&
                context.getSharedPreferences("album_picker_sessions", 0).all.isEmpty() }
            // Confirmation and cancellation both remove the session. Resume the old refresh while
            // leaving the finished host composed: it must not read the removed session.
            provider.release.countDown()
            compose.waitUntil(5_000) { provider.returned.count == 0L }
            compose.waitForIdle()
            assertEquals(1, cancellations)
        } finally {
            provider.release.countDown()
        }
    }

    @Test fun cameraActionRemainsUsableWhileTheInitialMediaQueryIsBlocked() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        val provider = BlockingMediaProvider()
        ShadowContentResolver.registerProviderInternal("media", provider)
        val attempts = AtomicInteger()
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?) {
                attempts.incrementAndGet()
                throw ActivityNotFoundException("No camera handler")
            }
        }
        try {
            show(registry, {})
            compose.waitUntil(5_000) { provider.entered.count == 0L }
            compose.onNodeWithText("拍摄").performClick()
            compose.waitUntil(5_000) { attempts.get() == 1 && ShadowToast.getTextOfLatestToast() == "没有可用相机" }
            assertEquals(1L, provider.release.count)
        } finally {
            provider.release.countDown()
        }
    }

    private fun show(
        registry: ActivityResultRegistry,
        onResult: (AlbumPickerResult) -> Unit,
        state: AlbumPickerState? = null,
        onCancel: () -> Unit = {},
        embedded: Boolean = false,
    ) {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                MaterialTheme {
                    AlbumPickerHost(
                        config = AlbumPickerConfig(
                            AlbumMediaFilter.IMAGES, 1,
                            singleSelectionFinishMode = SingleSelectionFinishMode.IMMEDIATE,
                            compression = AlbumCompressionConfig(enabled = false),
                        ),
                        onResult = onResult, onCancel = onCancel, modifier = Modifier.fillMaxSize(), state = state,
                        embedded = embedded,
                        appearance = AlbumPickerAppearance(), imageLoader = { _, _ -> ColorPainter(Color.Gray) },
                        animation = AlbumPickerAnimation.None,
                    )
                }
            }
        }
    }

    private class BlockingPickerProvider(private val failResult: Boolean) : ContentProvider() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val refreshEntered = CountDownLatch(1)
        val refreshRelease = CountDownLatch(1)
        val resultRead = CountDownLatch(1)
        // 确认时需要可读的 content URI；选择未压缩原件时仅读取描述符的长度。
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val (reader, writer) = ParcelFileDescriptor.createPipe()
            writer.close()
            return reader
        }
        private val queries = AtomicInteger()
        override fun onCreate() = true
        override fun getType(uri: Uri): String {
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            if (failResult) resultRead.countDown()
            return if (failResult) "application/octet-stream" else "image/jpeg"
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            if (queries.incrementAndGet() > 1) {
                refreshEntered.countDown()
                check(refreshRelease.await(10, TimeUnit.SECONDS))
            }
            resultRead.countDown()
            val columns = projection ?: arrayOf(android.provider.MediaStore.MediaColumns.DISPLAY_NAME)
            return MatrixCursor(columns).apply {
                addRow(columns.map<String, Any?> { column -> when (column) {
                    android.provider.MediaStore.MediaColumns.DISPLAY_NAME -> "picked.jpg"
                    android.provider.MediaStore.MediaColumns.MIME_TYPE -> "image/jpeg"
                    else -> 100L
                } }.toTypedArray())
            }
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private class BlockingMediaProvider : ContentProvider() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val returned = CountDownLatch(1)
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            entered.countDown()
            assertTrue("Test must release the provider", release.await(10, TimeUnit.SECONDS))
            returned.countDown()
            return MatrixCursor(projection ?: arrayOf("_id"))
        }
        override fun getType(uri: Uri) = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
