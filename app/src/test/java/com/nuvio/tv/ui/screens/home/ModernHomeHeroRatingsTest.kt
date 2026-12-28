package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.MDBListRatings
import com.nuvio.tv.domain.model.MDBListSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ModernHomeHeroRatingsTest {
    private val show = MDBListRatings(imdb = 8.0, tomatoes = 91.0, audience = 85.0)

    @Test
    fun `visible episode rating replaces show imdb`() {
        assertEquals(9.5, heroRatingsForSeries(show, episodeImdbRating = 9.5f)?.imdb)
    }

    @Test
    fun `no visible episode rating keeps show imdb`() {
        assertEquals(show, heroRatingsForSeries(show, episodeImdbRating = null))
    }

    @Test
    fun `show without imdb gets the visible episode score`() {
        val noImdb = show.copy(imdb = null)
        assertEquals(show.copy(imdb = 9.5), heroRatingsForSeries(noImdb, episodeImdbRating = 9.5f))
    }

    @Test
    fun `null and empty ratings stay unchanged`() {
        assertNull(heroRatingsForSeries(null, episodeImdbRating = 9.5f))
        assertEquals(MDBListRatings(), heroRatingsForSeries(MDBListRatings(), episodeImdbRating = 9.5f))
    }

    @Test
    fun `invisible episode rating changes nothing`() {
        val noImdb = show.copy(imdb = null)
        assertEquals(noImdb, heroRatingsForSeries(noImdb, episodeImdbRating = null))
    }

    // The hero draws only providers in this order, so a disabled IMDb score is never shown.
    @Test
    fun `disabled imdb is not in the rendered order`() {
        assertFalse("imdb" in MDBListSettings(showImdb = false).enabledRatingOrder())
    }

    @Test
    fun `other providers are untouched`() {
        assertEquals(show.copy(imdb = 9.5), heroRatingsForSeries(show, episodeImdbRating = 9.5f))
    }
}
