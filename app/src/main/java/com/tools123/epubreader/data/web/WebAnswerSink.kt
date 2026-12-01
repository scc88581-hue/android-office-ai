package com.tools123.epubreader.data.web

/**
 * The way back into the page for one batch of words.
 *
 * A batch is answered in pieces: the phone's model writes a word-run token by
 * token, so the page can show it growing, and each finished word-run goes back on
 * its own. One batch ends once and only once, with `finish` or with `fail`, and
 * the page drops its spinners there.
 */
interface WebAnswerSink {

    /**
     * The model is still writing this word-run. [text] is everything it has so far, which the
     * page script turns into the part it has not shown yet.
     */
    fun partial(pieceId: String, text: String)

    /** These word-runs are finished. */
    fun answered(answers: Map<String, String>)

    /** Nothing more is coming for this batch. */
    fun finish()

    /** This batch could not be answered, and [message] says why in the reader's language. */
    fun fail(message: String)
}
