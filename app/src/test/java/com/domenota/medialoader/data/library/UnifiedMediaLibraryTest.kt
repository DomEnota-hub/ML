package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import org.junit.Assert.*
import org.junit.Test

class UnifiedMediaLibraryTest {
    private fun ref(id: String, uri: String, date: Long = 10, app: Boolean = false,
                    aliases: Set<String> = emptySet()) = LibraryMediaRef(
        key = id, aliases = aliases + "uri:$uri",
        item = DownloadEntity(id, if (app) "instagram" else "device", "same.jpg", MediaType.PHOTO,
            DownloadState.COMPLETED, uri, 120, date), appDownloadId = id.takeIf { app },
    )

    @Test fun samePhysicalFileKeepsDownloadMetadataAndEveryRouteAlias() {
        val download = ref("download", "content://downloads/4", app = true, aliases = setOf("media:external:42"))
            .let { it.copy(item = it.item.copy(recognizedTitle = "Recognized title")) }
        val phone = ref("phone:image:42", "content://media/external/images/media/42", aliases = setOf("media:external:42"))
        val result = UnifiedMediaLibrary.merge(listOf(download), listOf(phone), emptySet()).single()
        assertEquals("download", result.key)
        assertEquals("Recognized title", result.item.recognizedTitle)
        assertTrue(result.aliases.containsAll(listOf("download", "phone:image:42", "uri:content://downloads/4")))
    }

    @Test fun equalNamesAndSizesDoNotMergeDifferentFiles() {
        val result = UnifiedMediaLibrary.merge(listOf(ref("app", "content://downloads/4", app = true)),
            listOf(ref("phone:image:42", "content://media/external/images/media/42")), emptySet())
        assertEquals(listOf("app", "phone:image:42"), result.map { it.key })
    }

    @Test fun privateIdentityBlocksEveryAliasEvenAcrossAnIntermediateReference() {
        val app = ref("app", "content://downloads/4", app = true, aliases = setOf("physical:4"))
        val bridge = ref("bridge", "content://media/42", aliases = setOf("physical:4", "canonical:42"))
        val phone = ref("phone:image:42", "content://documents/42", aliases = setOf("canonical:42"))
        val safe = ref("safe", "content://media/99")
        assertEquals(listOf("safe"), UnifiedMediaLibrary.merge(listOf(app), listOf(bridge, phone, safe),
            setOf("canonical:42")).map { it.key })
        assertTrue(UnifiedMediaLibrary.merge(listOf(app.copy(item = app.item.copy(isPrivate = true))),
            listOf(bridge, phone), emptySet()).isEmpty())
    }

    @Test fun orderingIsChronologicalAndStableAcrossInputOrder() {
        val a = ref("a", "content://a", 10)
        val b = ref("b", "content://b", 20)
        val c = ref("c", "content://c", 20)
        assertEquals(listOf("b", "c", "a"), UnifiedMediaLibrary.merge(emptyList(), listOf(a, c, b), emptySet()).map { it.key })
        assertEquals(listOf("b", "c", "a"), UnifiedMediaLibrary.merge(emptyList(), listOf(b, a, c), emptySet()).map { it.key })
    }

    @Test fun missingPhoneScanDoesNotRemoveValidDownloadAndUnplayableRowsStayOut() {
        val app = ref("app", "content://downloads/4", app = true)
        val pending = ref("pending", "content://pending").let { it.copy(item = it.item.copy(state = DownloadState.QUEUED)) }
        val hidden = ref("hidden", "content://hidden").let { it.copy(item = it.item.copy(hidden = true)) }
        val noUri = ref("none", "content://none").let { it.copy(item = it.item.copy(savedUri = null)) }
        assertEquals(listOf("app"), UnifiedMediaLibrary.merge(listOf(app), listOf(pending, hidden, noUri), emptySet()).map { it.key })
    }

    @Test fun incrementalIndexRebuildsConnectedGroupsAndMatchesFullAcrossMutations() {
        val index = IncrementalMediaIndex()
        val a = ref("a","content://a",app=true,aliases=setOf("left"))
        val b = ref("b","content://b",aliases=setOf("right")).copy(deviceAlbumId="camera",deviceAlbumName="Camera")
        val bridge = ref("bridge","content://bridge",aliases=setOf("left","right"))
        val safe = (0 until 200).map { ref("safe-$it","content://safe/$it",date=it.toLong()) }
        var rows = listOf(a,b,bridge) + safe
        fun verify(privacy: Set<String> = emptySet(), fence: String = "same"): IncrementalMediaIndex.Result {
            val result = index.update(rows,privacy,fence)
            assertEquals(UnifiedMediaLibrary.merge(rows,emptyList(),privacy), result.refs)
            assertEquals(UnifiedMediaLibrary.identities(rows),result.identities)
            return result
        }
        val first=verify()
        assertEquals(IncrementalMediaIndex.Work.FULL, first.work)
        val unchanged = verify()
        assertEquals(IncrementalMediaIndex.Work.UNCHANGED,unchanged.work)
        assertSame(first.refs,unchanged.refs)
        rows = rows.filterNot { it.key=="bridge" }
        val split = verify()
        assertEquals(IncrementalMediaIndex.Work.DELTA,split.work)
        assertEquals(2,split.rebuiltRows)
        assertSame(first.refs.single { it.key=="safe-100" },split.refs.single { it.key=="safe-100" })
        assertTrue(split.refs.any { it.key=="b" })
        rows = rows + bridge.copy(item=bridge.item.copy(isPrivate=true))
        val blocked=verify()
        assertEquals(IncrementalMediaIndex.Work.DELTA,blocked.work)
        assertFalse(blocked.refs.any { it.key in setOf("a","b","bridge") })
        assertTrue(blocked.identities.containsAll(setOf("left","right")))
        assertEquals(IncrementalMediaIndex.Work.FULL,verify(setOf("left")).work)
        assertEquals(IncrementalMediaIndex.Work.FULL,verify(setOf("left"),"revoked").work)
        rows=rows.reversed()
        assertEquals(IncrementalMediaIndex.Work.FULL,verify(setOf("left"),"revoked").work)
        rows=rows+rows.first()
        assertEquals(IncrementalMediaIndex.Work.FULL,verify(setOf("left"),"revoked").work)

        val random=kotlin.random.Random(971)
        rows=safe
        verify()
        repeat(150) { step ->
            val n=random.nextInt(240)
            val id="safe-$n"
            val old=rows.firstOrNull { it.key==id }
            rows=if(old==null) rows+ref(id,"content://safe/$n",date=step.toLong(),
                aliases=setOf("cluster-${n%19}"))
            else if(random.nextBoolean()) rows.filterNot { it.key==id }
            else rows.map { if(it.key==id) it.copy(
                item=it.item.copy(createdAtEpochMillis=step.toLong(),isPrivate=step%7==0),
                aliases=it.aliases+setOf("cluster-${step%19}")) else it }
            verify()
        }
    }

    @Test fun independentKindsReuseVisualAndRejectCrossKindAliasesEvenWhenSuppressed() {
        val visual=IncrementalMediaIndex()
        val audio=IncrementalMediaIndex()
        val v=ref("image","content://image",date=10,aliases=setOf("physical"))
        val a=ref("sound","content://sound",date=20).let { it.copy(item=it.item.copy(mediaType=MediaType.AUDIO)) }
        val first=visual.update(listOf(v),emptySet(),1)
        val music=audio.update(listOf(a),emptySet(),1)
        assertEquals(UnifiedMediaLibrary.merge(listOf(v,a),emptyList(),emptySet()),joinIndependentMediaKinds(first,music))
        val next=audio.update(listOf(a.copy(item=a.item.copy(createdAtEpochMillis=2))),emptySet(),1)
        val warm=visual.update(listOf(v),emptySet(),1)
        assertSame(first.refs,warm.refs)
        assertEquals(IncrementalMediaIndex.Work.UNCHANGED,warm.work)
        assertEquals(listOf("image","sound"),joinIndependentMediaKinds(warm,next)?.map { it.key })
        val privateAudio=a.copy(aliases=a.aliases+"physical",item=a.item.copy(isPrivate=true))
        val collision=audio.update(listOf(privateAudio),emptySet(),1)
        assertTrue(collision.refs.isEmpty())
        assertNull(joinIndependentMediaKinds(warm,collision))
        assertTrue(UnifiedMediaLibrary.merge(listOf(v,privateAudio),emptyList(),emptySet()).isEmpty())
        val sameKey=audio.update(listOf(a.copy(key=v.key)),emptySet(),1)
        assertNull(joinIndependentMediaKinds(warm,sameKey))
        val sameId=audio.update(listOf(a.copy(item=a.item.copy(id=v.item.id))),emptySet(),1)
        assertNull(joinIndependentMediaKinds(warm,sameId))
    }
    @Test fun visualCatalogChecksRawAudioAliasesIncludingPrivateAndHiddenGroups() {
        val photo = ref("photo", "content://photo", aliases = setOf("physical"))
        val visual = IncrementalMediaIndex().update(listOf(photo), emptySet(), 1)
        val song = ref("song", "content://song").let { it.copy(item = it.item.copy(mediaType = MediaType.AUDIO)) }
        assertTrue(visualKindIsIndependent(visual, listOf(song)))
        assertSame(visual.refs, visual.refs.takeIf { visualKindIsIndependent(visual, listOf(song)) })
        val collision = song.copy(aliases = song.aliases + "physical", item = song.item.copy(isPrivate = true))
        assertFalse(visualKindIsIndependent(visual, listOf(collision)))
        assertTrue(UnifiedMediaLibrary.merge(listOf(photo, collision), emptyList(), emptySet()).isEmpty())
        assertFalse(visualKindIsIndependent(visual, listOf(song.copy(key = photo.key))))
        assertFalse(visualKindIsIndependent(visual, listOf(song.copy(item = song.item.copy(id = photo.item.id, hidden = true)))))
        // Suppressed visual groups retain their identities too: the independent
        // path must not lose the mixed merge's privacy decision through a bridge.
        val blocked = IncrementalMediaIndex().update(listOf(photo), setOf("physical"), 1)
        assertTrue(blocked.refs.isEmpty())
        assertFalse(visualKindIsIndependent(blocked, listOf(collision)))
    }

}
