package com.hhst.youtubelite.mod38

import com.hhst.youtubelite.core.ThumbnailFailure
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * mod.38: "save image" used to show one blanket network line for every cause.
 * These are the reasons the fetch layer reports, mapped to what he can act on.
 */
class ThumbnailFailureTest {

    @Test
    fun aMissingArtworkIsNotANetworkProblem() {
        assertEquals(ThumbnailFailure.NO_IMAGE, ThumbnailFailure.of("http_404"))
        assertEquals(ThumbnailFailure.NO_IMAGE, ThumbnailFailure.of("http_204"))
        assertEquals(ThumbnailFailure.NO_IMAGE, ThumbnailFailure.of("no_image"))
    }

    @Test
    fun aRefusedOrLimitedRequestIsNamedAsSuch() {
        assertEquals(ThumbnailFailure.REFUSED, ThumbnailFailure.of("http_403"))
        assertEquals(ThumbnailFailure.RATE_LIMITED, ThumbnailFailure.of("http_429"))
    }

    @Test
    fun connectionFailuresAndServerErrorsReadAsOffline() {
        assertEquals(ThumbnailFailure.OFFLINE, ThumbnailFailure.of("transport_failed"))
        assertEquals(ThumbnailFailure.OFFLINE, ThumbnailFailure.of("host_rejected"))
        assertEquals(ThumbnailFailure.OFFLINE, ThumbnailFailure.of("http_503"))
    }

    @Test
    fun aFailedWriteIsAStorageProblem() {
        assertEquals(ThumbnailFailure.STORAGE, ThumbnailFailure.of("store_failed"))
        assertEquals(ThumbnailFailure.STORAGE, ThumbnailFailure.of("ENOSPC"))
    }

    @Test
    fun aDamagedImageIsReportedAsDamaged() {
        assertEquals(ThumbnailFailure.CORRUPT, ThumbnailFailure.of("decode_failed"))
        assertEquals(ThumbnailFailure.CORRUPT, ThumbnailFailure.of("body_limit"))
    }

    @Test
    fun aRowWithNoUrlSaysSo() {
        assertEquals(ThumbnailFailure.NO_URL, ThumbnailFailure.of("no_url"))
    }

    @Test
    fun unknownAndEmptyReasonsFallBackToTheGenericLine() {
        assertEquals(ThumbnailFailure.UNKNOWN, ThumbnailFailure.of(null))
        assertEquals(ThumbnailFailure.UNKNOWN, ThumbnailFailure.of(""))
        assertEquals(ThumbnailFailure.UNKNOWN, ThumbnailFailure.of("something-else"))
        assertEquals(ThumbnailFailure.UNKNOWN, ThumbnailFailure.of("http_418"))
    }
}
