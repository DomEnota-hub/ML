package com.domenota.medialoader.ui.components

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.domenota.medialoader.ui.theme.MediaLoaderColors
import com.domenota.medialoader.ui.theme.LightColors
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class FullSongQueryFieldTest {
    @Test fun bothThemesUseNeutralInkEvenWhenParentTextStyleHasAccent() {
        for(scheme in listOf(MediaLoaderColors,LightColors)) {
            val inherited=TextStyle(color=scheme.primary,fontSize=18.sp)
            val actual=fullSongQueryTextStyle(inherited,scheme.onSurface)
            assertEquals(scheme.onSurface,actual.color)
            assertNotEquals(scheme.primary,actual.color)
            assertEquals(inherited.fontSize,actual.fontSize)
        }
    }
    @Test fun bothProviderDialogsUseSharedQueryFieldsWithoutReplacingCallbacks() {
        val root=listOf(File("src/main/java"),File("app/src/main/java")).first{it.isDirectory}
        val dir=File(root,"com/domenota/medialoader/ui/components")
        for(name in listOf("HitMozSearchDialog.kt","MuzmoSearchDialog.kt")) {
            val source=File(dir,name).readText()
            assertEquals(name,2,Regex("""FullSongQueryField\(""").findAll(source).count())
            assertTrue(source.contains("label = \"Исполнитель\""))
            assertTrue(source.contains("label = \"Название\""))
        }
    }
}
