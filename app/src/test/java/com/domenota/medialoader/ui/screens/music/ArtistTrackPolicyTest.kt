package com.domenota.medialoader.ui.screens.music

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.*
import com.domenota.medialoader.data.playback.PublicMediaIdentity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistTrackPolicyTest {
    private fun row(id: String, artist: String) = DownloadEntity(id, "device", "$id.mp3", MediaType.AUDIO,
        DownloadState.COMPLETED, "content://media/external/audio/media/$id", null, 0, sourceAudioArtist = artist)

    @Test fun transliterationAndCollaborationMatchWholeArtistCreditsInBothDirections() {
        val rows = listOf(row("1", "ЛСП"), row("2", "lSp"), row("3", "PHARAOH feat. ЛСП"), row("4", "LSPX"),
            row("5", "MUKKA"), row("6", "МУККА"), row("7", "ЛСП / PHARAOH"))
        assertEquals(listOf("1", "2", "3", "7"), ArtistTrackPolicy.tracks("LSP", rows, emptySet()).map { it.id })
        assertEquals(ArtistTrackPolicy.tracks("ЛСП", rows, emptySet()), ArtistTrackPolicy.tracks("LSP", rows, emptySet()))
        assertEquals(listOf("5", "6"), ArtistTrackPolicy.tracks("мукка", rows, emptySet()).map { it.id })
        assertEquals(listOf("AC/DC"), ArtistTrackPolicy.artists("AC/DC"))
        assertEquals(listOf("Король и Шут"), ArtistTrackPolicy.artists("Король и Шут"))
        assertEquals(listOf("Men With Hats"), ArtistTrackPolicy.artists("Men With Hats"))
        val band = row("8", "Король и Шут")
        assertEquals(listOf(band), ArtistTrackPolicy.tracks("Korol i Shut", listOf(band), emptySet()))
        assertTrue(ArtistTrackPolicy.tracks("Шут", listOf(band), emptySet()).isEmpty())
        assertEquals(listOf("ЛСП", "PHARAOH"), ArtistTrackPolicy.artists("ЛСП feat. PHARAOH"))
        assertTrue(ArtistTrackPolicy.tracks("", rows, emptySet()).isEmpty())
    }

    @Test fun inaccessibleRowsAndUriAliasesNeverAppearAndPhysicalAddressIsDeduplicated() {
        val allowed = row("1", "ЛСП")
        val blocked = row("2", "LSP")
        val rows = listOf(allowed, allowed.copy(id = "alias"), blocked, row("3", "ЛСП").copy(isPrivate = true),
            row("4", "ЛСП").copy(hidden = true), row("5", "ЛСП").copy(savedUri = null),
            row("6", "ЛСП").copy(mediaType = MediaType.VIDEO), row("7", "ЛСП").copy(state = DownloadState.RUNNING))
        assertEquals(listOf(allowed), ArtistTrackPolicy.tracks("LSP", rows, PublicMediaIdentity.uriKeys(blocked.savedUri!!)))
        assertTrue(ArtistTrackPolicy.tracks("LSP", listOf(allowed), setOf("1")).isEmpty())
        assertTrue(ArtistTrackPolicy.tracks("LSP", listOf(allowed.copy(recognizedArtist = "Another")), emptySet()).isEmpty())
    }
}
