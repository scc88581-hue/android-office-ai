package com.tools123.epubreader.data.web

/**
 * One run of page words, with the page those words were taken out of.
 *
 * A small model translates a menu label or a one-word link wrongly when it sees only that
 * fragment: "Star" on a repository page and "Star" on a review site are different words. The
 * page sends the title and site of the page each run came from as the context of that run, so
 * the model can tell them apart.
 */
data class WebPiece(
    val id: String,
    val source: String,
    val context: String? = null,
)
