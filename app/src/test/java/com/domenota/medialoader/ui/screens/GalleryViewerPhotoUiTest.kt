package com.domenota.medialoader.ui.screens

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.*
import com.domenota.medialoader.ui.screens.gallery.GalleryMediaViewer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryViewerPhotoUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun photoRotateChangesDisplayedPixelsWithoutChangingActivityOrientation() {
        val item=photo("Rotation")
        var open by mutableStateOf(true)
        val portrait=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        compose.runOnIdle{compose.activity.requestedOrientation=portrait}
        compose.setContent{MaterialTheme{if(open)Viewer(item,listOf(item)){}}}
        compose.waitUntil(5000){compose.onAllNodesWithContentDescription("Rotation").fetchSemanticsNodes().isNotEmpty()}
        for(angle in listOf(90,180,270)){
            compose.onNodeWithContentDescription("Повернуть").performClick()
            compose.onNodeWithContentDescription("Rotation").assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,"Поворот: $angle°"))
            compose.runOnIdle{assertEquals(portrait,compose.activity.requestedOrientation)}
        }
        compose.onNodeWithContentDescription("Повернуть").performClick()
        compose.onNodeWithContentDescription("Rotation").assert(SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsProperties.StateDescription))
        compose.runOnIdle{open=false}
        compose.runOnIdle{assertEquals(portrait,compose.activity.requestedOrientation)}
    }

    @Test fun viewerNormalizesExifOrientationWithoutChangingSource() {
        val file=File(compose.activity.cacheDir,"viewer-exif.jpg")
        val bitmap=Bitmap.createBitmap(80,40,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.BLUE)}
        file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.JPEG,100,it)}
        bitmap.recycle()
        android.media.ExifInterface(file.absolutePath).apply{
            setAttribute(android.media.ExifInterface.TAG_ORIENTATION,"6")
            saveAttributes()
        }
        val before=file.readBytes()
        val decoded=requireNotNull(decodeLocalImage(compose.activity,Uri.fromFile(file),orient=true))
        try{
            assertEquals(40,decoded.sourceWidth)
            assertEquals(80,decoded.sourceHeight)
            assertEquals(40,decoded.bitmap.width)
            assertEquals(80,decoded.bitmap.height)
            org.junit.Assert.assertArrayEquals(before,file.readBytes())
        }finally{decoded.bitmap.recycle()}
    }

    @Test fun deletingCurrentPhotoPublishesNeighborAndKeepsItAfterAnotherQueueUpdate() {
        val first = photo("First")
        val middle = photo("Middle")
        val last = photo("Last")
        val newest = photo("New")
        var rows by mutableStateOf(listOf(first, middle, last))
        var current: String? = null
        compose.setContent { MaterialTheme { Viewer(middle, rows) { current = it.id } } }
        compose.waitForIdle()
        assertEquals("Middle", current)
        compose.runOnIdle { rows = listOf(first, last) }
        compose.waitForIdle()
        assertEquals("Last", current)
        compose.runOnIdle { rows = listOf(first, last, newest) }
        compose.waitForIdle()
        assertEquals("Last", current)
    }

    @Test fun initialMissingSelectionDoesNotPublishNeighbor() {
        val selected = photo("MissingInitial")
        val neighbor = photo("OtherInitial")
        var current: String? = null
        compose.setContent { MaterialTheme { Viewer(selected, listOf(neighbor)) { current = it.id } } }
        compose.waitForIdle()
        assertEquals(null, current)
    }

    @Test fun exactRouteNeverPublishesNeighborOnTransientQueueRemoval() {
        val selected = photo("RouteSelected")
        val neighbor = photo("RouteNeighbor")
        var rows by mutableStateOf(listOf(selected, neighbor))
        var current: String? = null
        var closed = false
        compose.setContent { MaterialTheme {
            GalleryMediaViewer(selected, rows, { closed = true }, {}, {}, {}, emptySet(), { _, _ -> }, emptyList(),
                { _, _ -> }, {}, {}, { current = it.id }, allowNeighborOnQueueRemoval = false)
        } }
        compose.waitForIdle()
        assertEquals(selected.id, current)
        compose.runOnIdle { rows = listOf(neighbor) }
        compose.waitForIdle()
        assertEquals(selected.id, current)
        org.junit.Assert.assertTrue(closed)
    }

    @Test fun reorderingQueueKeepsSelectedIdentityRatherThanNumericPage() {
        val first = photo("FirstReorder")
        val selected = photo("SelectedReorder")
        val last = photo("LastReorder")
        var rows by mutableStateOf(listOf(first, selected, last))
        val published = mutableListOf<String>()
        compose.setContent { MaterialTheme { Viewer(selected, rows) { published += it.id } } }
        compose.waitForIdle()
        compose.runOnIdle { rows = listOf(last, first, selected) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(setOf(selected.id), published.toSet()) }
    }

    @Test fun photoViewportDoesNotShrinkWhenOverlayPanelsAreVisibleOrHidden() {
        val item = photo("Viewport")
        compose.setContent { MaterialTheme { Viewer(item, listOf(item)) {} } }
        compose.waitUntil(5000) {
            compose.onAllNodesWithContentDescription("Viewport").fetchSemanticsNodes().isNotEmpty()
        }
        val image = compose.onNodeWithContentDescription("Viewport")
        val withPanels = image.fetchSemanticsNode().boundsInRoot
        val header = compose.onNodeWithContentDescription("Назад").fetchSemanticsNode().boundsInRoot
        val toolbar = compose.onNodeWithContentDescription("Поделиться").fetchSemanticsNode().boundsInRoot
        // The image, for both photo and video pager pages, fills the same root
        // while the two control strips float above it instead of reserving space.
        org.junit.Assert.assertTrue("Header must overlay the image", withPanels.top <= header.top + 1f)
        org.junit.Assert.assertTrue("Toolbar must overlay the image", withPanels.bottom >= toolbar.bottom - 1f)
        image.performTouchInput { click() }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Поделиться").assertDoesNotExist()
        val withoutPanels = image.fetchSemanticsNode().boundsInRoot
        assertEquals(withPanels.width, withoutPanels.width, 1f)
        assertEquals(withPanels.height, withoutPanels.height, 1f)
        assertEquals(withPanels.top, withoutPanels.top, 1f)
        assertEquals(withPanels.bottom, withoutPanels.bottom, 1f)
        image.performTouchInput { advanceEventTime(400); click() }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Поделиться").assertExists()
        val restored = image.fetchSemanticsNode().boundsInRoot
        assertEquals(withPanels.height, restored.height, 1f)
    }

    @Test fun photoTapHidesAndRestoresPanelsAndSwipeChangesFileWithoutArrows() {
        val first = photo("First")
        val last = photo("Last")
        var current: String? = null
        compose.setContent { MaterialTheme { Viewer(first, listOf(first, last)) { current = it.id } } }
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("First").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Ещё").assertDoesNotExist()
        compose.onNodeWithContentDescription("Действия с файлом").performClick()
        compose.onNodeWithText("Сведения").assertExists()
        compose.onNodeWithText("Найти трек").assertDoesNotExist()
        compose.onNodeWithText("Сведения").performClick()
        compose.onNodeWithText("Закрыть").performClick()
        compose.onNodeWithContentDescription("Поделиться").assertExists()
        compose.onNodeWithContentDescription("First").performTouchInput { click() }
        // A single tap is delivered after the double-tap recognition window.
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Поделиться").assertDoesNotExist()
        compose.onNodeWithContentDescription("First").performTouchInput { advanceEventTime(400); click() }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Поделиться").assertExists()
        compose.onNodeWithContentDescription("Предыдущий файл").assertDoesNotExist()
        compose.onNodeWithContentDescription("Следующий файл").assertDoesNotExist()
        compose.onNodeWithContentDescription("First").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals("Last", current)
    }

    @Composable private fun Viewer(item: DownloadEntity, rows: List<DownloadEntity>, onCurrent: (DownloadEntity) -> Unit) {
        GalleryMediaViewer(item, rows, {}, {}, {}, {}, emptySet(), { _, _ -> }, emptyList(), { _, _ -> }, {}, {}, onCurrent)
    }

    private fun photo(id: String): DownloadEntity {
        val file = File(compose.activity.cacheDir, "viewer-$id.png")
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return DownloadEntity(id, "device", id, MediaType.PHOTO, DownloadState.COMPLETED,
            Uri.fromFile(file).toString(), file.length(), 1_000_000)
    }
}
