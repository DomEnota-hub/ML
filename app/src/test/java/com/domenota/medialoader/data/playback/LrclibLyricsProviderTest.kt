package com.domenota.medialoader.data.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class LrclibLyricsProviderTest {
    private val track=LyricsTrackSignature("Test & tune","Test artist","Test album",120000)
    private fun row(id:Int,album:String="Test album",duration:Int=120)=
        """{"id":$id,"trackName":"Test & tune","artistName":"Test artist","albumName":"$album","duration":$duration,"instrumental":false,"plainLyrics":"Invented fixture","syncedLyrics":"[00:01.00]Invented fixture"}"""
    @Test fun strictMatchingAndSyncedLyrics() {
        val hits=LrclibProtocol.parse("[${row(1)},${row(2,"Different album")}]")
        val found=LrclibProtocol.automatic(track,hits)
        assertEquals(1L,found?.candidate?.id)
        assertEquals(LyricsOrigin.LRCLIB,found?.lyrics?.origin)
        assertEquals(1000L,found?.lyrics?.timed?.single()?.atMs)
        assertNull(LrclibProtocol.automatic(track.copy(album=null),hits))
        assertNull(LrclibProtocol.automatic(track,LrclibProtocol.parse("[${row(1)},${row(2)}]")))
        assertNull(LrclibProtocol.automatic(track,LrclibProtocol.parse("[${row(1,duration=123)}]")))
    }
    @Test fun queryUsesOnlyEncodedTitleAndArtist() {
        val url=LrclibProtocol.url(track)
        assertEquals("https://lrclib.net/api/search?track_name=Test+%26+tune&artist_name=Test+artist",url)
        assertFalse(url.contains("album"))
    }
    @Test fun retryAfterStopsRequestsAndRevokedAccessNeverSends()=runBlocking {
        var now=1000L;var requests=0
        val provider=LrclibLyricsProvider({_,_->requests++;LyricsHttpResponse(429,"text/plain","120",null)}, {now}, {now+=it})
        assertTrue(provider.search(track){false} is LyricsLookup.Revoked)
        assertEquals(0,requests)
        assertEquals(LyricsLookup.RetryLater(120),provider.search(track){true})
        now+=100000
        assertTrue(provider.search(track){true} is LyricsLookup.RetryLater)
        assertEquals(1,requests)
    }
    @Test fun sequentialRequestsRespectMinimumSpacing()=runBlocking {
        var now=1000L
        val sent=mutableListOf<Long>()
        val provider=LrclibLyricsProvider({_,_->sent.add(now);LyricsHttpResponse(200,"application/json",null,"[]")},{now},{now+=it})
        assertTrue(provider.search(track){true} is LyricsLookup.Matches)
        assertTrue(provider.search(track){true} is LyricsLookup.Matches)
        assertEquals(listOf(1000L,2000L),sent)
    }
    @Test fun nonJsonAndMalformedPayloadAreNotNotFound()=runBlocking {
        val bad=LrclibLyricsProvider({_,_->LyricsHttpResponse(200,"text/html",null,"[]")},{1000L},{})
        assertEquals(LyricsLookup.Unavailable,bad.search(track){true})
        val malformed=LrclibLyricsProvider({_,_->LyricsHttpResponse(200,"application/json",null,"broken")},{1000L},{})
        assertEquals(LyricsLookup.Unavailable,malformed.search(track){true})
    }
    @Test fun bothSupplierVersionsRemainSelectableWithoutChangingWordsOrPauseTiming() {
        val payload=row(1).replace("Invented fixture\",\"syncedLyrics", "Plain original\",\"syncedLyrics")
            .replace("[00:01.00]Invented fixture", "[00:01.00]Synced original\\n[00:02.00]\\n[00:03.00]Last line")
        val hit=LrclibProtocol.parse("[$payload]").single()
        assertEquals(2,hit.variants.size)
        assertEquals("Plain original",hit.variants.single{it.timed.isEmpty()}.plain)
        val timed=hit.variants.single{it.timed.isNotEmpty()}
        assertEquals(listOf(1000L,2000L,3000L),timed.timed.map{it.atMs})
        assertEquals("",timed.timed[1].text)
        assertEquals("Synced original",timed.timed[0].text)
    }

    @Test fun conflictingSupplierWordsRequireExplicitSelection() {
        val payload=org.json.JSONObject(row(1))
            .put("plainLyrics","Amber river")
            .put("syncedLyrics","[00:01.00]Silver river")
        val hits=LrclibProtocol.parse("[$payload]")
        assertNull(LrclibProtocol.automatic(track,hits))
        assertEquals(2,hits.single().variants.size)
        assertEquals("Amber river",hits.single().plainLyrics?.plain)
        assertEquals("Silver river",hits.single().lyrics?.timed?.single()?.text)
    }

    @Test fun formattingEquivalentVersionsStayAutomaticAndUnmodified() {
        val payload=org.json.JSONObject(row(1))
            .put("plainLyrics","Ёлка, у дома")
            .put("syncedLyrics","[00:01.00]елка\n[00:02.00]\n[00:03.00]У ДОМА!")
        val hit=LrclibProtocol.automatic(track,LrclibProtocol.parse("[$payload]"))
        assertNotNull(hit)
        assertEquals("Ёлка, у дома",hit?.plainLyrics?.plain)
        assertEquals(listOf("елка","","У ДОМА!"),hit?.lyrics?.timed?.map{it.text})
        assertEquals(listOf(1000L,2000L,3000L),hit?.lyrics?.timed?.map{it.atMs})
    }

    @Test fun wordBoundariesAndEmptyWordStreamsCannotCreateAgreement() {
        for((plain,synced)in listOf("ab c" to "a bc","..." to "!!!")) {
            val payload=org.json.JSONObject(row(1)).put("plainLyrics",plain)
                .put("syncedLyrics","[00:01.00]$synced")
            assertNull(LrclibProtocol.automatic(track,LrclibProtocol.parse("[$payload]")))
        }
    }

    @Test fun singleSupplierVersionRemainsAutomatic() {
        val timed=org.json.JSONObject(row(1)).put("plainLyrics",org.json.JSONObject.NULL)
        val timedHit=LrclibProtocol.automatic(track,LrclibProtocol.parse("[$timed]"))
        assertEquals(1000L,timedHit?.lyrics?.timed?.single()?.atMs)
        assertNull(timedHit?.plainLyrics)
        val plain=org.json.JSONObject(row(1)).put("syncedLyrics",org.json.JSONObject.NULL)
        val plainHit=LrclibProtocol.automatic(track,LrclibProtocol.parse("[$plain]"))
        assertNotNull(plainHit)
        assertEquals("Invented fixture",plainHit?.lyrics?.plain)
        assertTrue(plainHit?.lyrics?.timed?.isEmpty()==true)
    }

    @Test fun expandedPlanIsPrioritizedUniqueAndBounded() {
        val target=LyricsTrackSignature("Песня (Remix)","ЛСП, ИНЭЙТИС, HOTZEN, Тест",null,120000)
        val variants=LyricsSearchVariants.plan(target)
        assertEquals(20,variants.size)
        assertEquals(target,variants.first())
        assertEquals(variants.size,variants.map{LyricsSearchVariants.normalized(it.title) to LyricsSearchVariants.normalized(it.artist)}.distinct().size)
        assertTrue(variants.any{it.artist=="ЛСП"})
        assertTrue(variants.any{it.title=="Песня"})
        assertTrue(LyricsSearchVariants.artistSuggestions("ЛСП").contains("LSP"))
        assertTrue(LyricsSearchVariants.artistSuggestions("LSP").contains("ЛСП"))
        assertTrue(variants.all{it.durationMs==target.durationMs && it.eligible})
        assertFalse(LyricsSearchVariants.plausible(target,target.copy(durationMs=123000)))
        assertFalse(LyricsSearchVariants.plausible(target,target.copy(title="Unrelated title")))
    }
    @Test fun expandedSearchStopsAtSuitableExplicitCandidatesAndKeepsSpacing()=runBlocking {
        val target=track.copy(artist="Test artist, Guest",album=null)
        val plan=LyricsSearchVariants.plan(target)
        val sent=mutableListOf<Pair<String,Long>>();var now=1000L
        val provider=LrclibLyricsProvider({url,_->
            sent+=url to now
            val variant=plan[sent.size-1]
            val payload=org.json.JSONObject(row(sent.size)).put("trackName",variant.title).put("artistName",variant.artist)
                .put("duration",if(sent.size==1)150 else 120)
            LyricsHttpResponse(200,"application/json",null,"[$payload]")
        },{now},{now+=it})
        val found=provider.searchExpanded(target){true} as LyricsLookup.Matches
        assertEquals(listOf(2L),found.hits.map{it.candidate.id})
        assertEquals(plan.take(2).map(LrclibProtocol::url),sent.map{it.first})
        assertEquals(listOf(1000L,2000L),sent.map{it.second})
    }
    @Test fun expandedMissCacheExpiresAndManualLookupStillPermitsRetry()=runBlocking {
        var now=1000L;var requests=0
        val target=LyricsTrackSignature("Песня (Remix)","ЛСП, ИНЭЙТИС, HOTZEN, Тест",null,120000)
        val provider=LrclibLyricsProvider({_,_->requests++;LyricsHttpResponse(200,"application/json",null,"[]")},{now},{now+=it})
        assertEquals(LyricsLookup.Matches(emptyList()),provider.searchExpanded(target){true})
        assertEquals(20,requests)
        assertEquals(LyricsLookup.Matches(emptyList()),provider.searchExpanded(target){true})
        assertEquals(20,requests)
        provider.search(target){true}
        assertEquals(21,requests)
        now+=301000L
        provider.searchExpanded(target){true}
        assertEquals(41,requests)
    }
    @Test fun expandedSearchHonorsRateLimitAndRevocationWithoutExtraRequests()=runBlocking {
        val target=track.copy(artist="Test artist & Guest")
        var sent=0;var now=1000L
        val limited=LrclibLyricsProvider({_,_->sent++;LyricsHttpResponse(429,"text/plain","120",null)},{now},{now+=it})
        assertEquals(LyricsLookup.RetryLater(120),limited.searchExpanded(target){true})
        assertTrue(limited.searchExpanded(target){true} is LyricsLookup.RetryLater)
        assertEquals(1,sent)
        var permitted=true
        val revoked=LrclibLyricsProvider({_,_->sent++;permitted=false;LyricsHttpResponse(200,"application/json",null,"[]")},{now},{now+=it})
        assertEquals(LyricsLookup.Revoked,revoked.searchExpanded(target){permitted})
        assertEquals(2,sent)
    }

    @Test fun expandedSearchCancellationPropagatesWithoutAnotherTransportCall()=runBlocking {
        var sent=0;val target=track.copy(artist="Test artist & Guest")
        val provider=LrclibLyricsProvider({_,_->sent++;LyricsHttpResponse(404,null,null,null)},{1000L},{throw kotlinx.coroutines.CancellationException("Cancelled")})
        var cancelled=false
        try{provider.searchExpanded(target){true}}catch(_:kotlinx.coroutines.CancellationException){cancelled=true}
        assertTrue(cancelled)
        assertEquals(1,sent)
    }

}
