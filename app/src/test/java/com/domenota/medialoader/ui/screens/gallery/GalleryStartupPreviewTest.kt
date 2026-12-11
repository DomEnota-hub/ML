package com.domenota.medialoader.ui.screens.gallery

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.library.*
import com.domenota.medialoader.ui.GalleryStartupDisplay
import com.domenota.medialoader.ui.components.BackgroundLibraryValue
import com.domenota.medialoader.ui.screens.GalleryModeScreen
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w390dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryStartupPreviewTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    @Test fun cachedCountsAndCameraAppearWhileLiveCatalogueIsPendingWithoutMediaActions(){
        val tab=mutableIntStateOf(1)
        val row=StartupMedia("a","content://media/external/images/media/1","a.jpg",MediaType.PHOTO,1,1,
            null,"camera",false,null,null)
        val snapshot=StartupGallery(listOf(StartupAlbumView(StartupAlbum("device:camera","Камера","Телефон",77,"a"),row)),
            123,4,0,row,null,null,listOf(row),"device:camera",listOf(row))
        val allowed=mutableStateOf(true)
        val excluded=setOf("device:other")
        assertTrue(GalleryAlbumSettingsStore(compose.activity).save(LibrarySource.PHONE.name,
            GalleryAlbumSettings(excludedFromMedia=excluded)))
        val preview=GalleryStartupDisplay(snapshot,{allowed.value},{false},excludedFromMedia=excluded)
        var opened=0
        compose.setContent{MaterialTheme{
            GalleryModeScreen(emptyList(),LibrarySource.PHONE,true,null,emptyList(),emptyList(),
                {Text("Шапка")},{_,_->opened++},{},{_,_->},{_,_->},{"new"},{},{},{_,_->},{},
                searchVisible=false,tabOverride=tab.intValue,onTabChange={tab.intValue=it},
                preparedBrowse=BackgroundLibraryValue(GalleryBrowseInventory.EMPTY,false,false),
                albumCatalogComplete=false,startup=preview)
        }}
        compose.onNodeWithTag("gallery-startup-preview").assertExists()
        compose.onNodeWithText("123").assertExists()
        compose.onNodeWithText("77").assertExists()
        compose.onNodeWithText("Камера").performClick()
        compose.onNodeWithTag("gallery-startup-preview").assertExists()
        compose.onNodeWithText("Камера").assertExists()
        compose.onNodeWithContentDescription("a.jpg").assertDoesNotExist()
        assertEquals(0,opened)
        // Revocation removes the cached route before a fresh catalogue exists.
        compose.runOnIdle { allowed.value=false }
        compose.onNodeWithTag("gallery-startup-preview").assertDoesNotExist()
        compose.onNodeWithTag("gallery-catalog-pending").assertExists()
        compose.onNodeWithText("123").assertDoesNotExist()
        assertEquals(0,opened)
    }
}
