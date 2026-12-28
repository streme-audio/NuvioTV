package com.nuvio.tv.data.repository

import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MDBListRatings
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.PosterShape

// Fork patch: an extension in its own file so MDBListRepository.kt stays identical to upstream.
suspend fun MDBListRepository.getRatingsForItem(itemId: String, itemType: String): MDBListRatings? {
    val meta = Meta(
        id = itemId,
        type = when (itemType.lowercase()) {
            "series", "tv", "show", "tvshow" -> ContentType.SERIES
            else -> ContentType.MOVIE
        },
        name = itemId,
        poster = null,
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = null,
        imdbRating = null,
        genres = emptyList(),
        runtime = null,
        director = emptyList(),
        cast = emptyList(),
        videos = emptyList(),
        country = null,
        awards = null,
        language = null,
        links = emptyList()
    )
    return getRatingsForMeta(meta, itemId, itemType)?.ratings
}
