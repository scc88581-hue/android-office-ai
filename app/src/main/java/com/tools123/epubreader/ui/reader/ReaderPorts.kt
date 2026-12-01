package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.ChapterEntity
import com.tools123.epubreader.data.db.ProgressEntity
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.data.prefs.PlaybackSettings
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.SettingsStore
import com.tools123.epubreader.data.prefs.SpeechSettings
import com.tools123.epubreader.data.prefs.TranslationMode
import com.tools123.epubreader.data.repo.BookRepository
import com.tools123.epubreader.data.repo.ChapterPayload
import com.tools123.epubreader.data.repo.TranslationEvent
import com.tools123.epubreader.data.repo.TranslationRepository
import com.tools123.epubreader.data.speech.SpeechHub
import com.tools123.epubreader.data.speech.SpeechPlayer
import kotlinx.coroutines.flow.Flow

interface ReaderBooksPort {
    suspend fun book(id: String): BookEntity?

    suspend fun open(id: String)

    suspend fun chapters(bookId: String): List<ChapterEntity>

    suspend fun progress(bookId: String): ProgressEntity?

    suspend fun chapterPayload(book: BookEntity, chapter: ChapterEntity): ChapterPayload

    suspend fun saveProgress(bookId: String, chapterHref: String, ratio: Float)
}

interface ReaderSettingsPort {
    val apiConfig: Flow<ApiConfig>
    val translationMode: Flow<TranslationMode>
    val readingStyle: Flow<ReadingStyle>
    val playbackSettings: Flow<PlaybackSettings>
    val speechSettings: Flow<SpeechSettings>

    suspend fun setTranslationMode(value: TranslationMode)

    suspend fun setReadingStyle(value: ReadingStyle)

    suspend fun setPlaybackSettings(value: PlaybackSettings)
}

interface ReaderTranslatePort {
    suspend fun cachedMap(
        bookId: String,
        chapterHref: String,
        config: ApiConfig,
        units: List<TranslateUnit>,
    ): Map<String, String>

    fun translateChapter(
        bookId: String,
        chapterHref: String,
        units: List<TranslateUnit>,
        config: ApiConfig,
        contextByPid: Map<String, String> = emptyMap(),
        genre: String? = null,
        sticky: Boolean = false,
    ): Flow<TranslationEvent>

    suspend fun translateOne(
        bookId: String,
        chapterHref: String,
        unit: TranslateUnit,
        config: ApiConfig,
        context: String? = null,
        genre: String? = null,
        force: Boolean = false,
    ): String

    suspend fun saveTranslation(
        bookId: String,
        chapterHref: String,
        unit: TranslateUnit,
        config: ApiConfig,
        text: String,
        pinned: Boolean,
    ): Boolean

    suspend fun setPinned(bookId: String, chapterHref: String, pid: String, config: ApiConfig, pinned: Boolean)

    fun polishChapter(
        bookId: String,
        chapterHref: String,
        config: ApiConfig,
        genre: String? = null,
    ): Flow<TranslationEvent>

    suspend fun classifyGenre(sample: String, config: ApiConfig): String
}

interface ReaderVoicePort {
    fun playerFor(settings: SpeechSettings, api: ApiConfig, playback: PlaybackSettings): SpeechPlayer

    fun endSession(player: SpeechPlayer)

}

class ReaderBooksAdapter(private val books: BookRepository) : ReaderBooksPort {

    override suspend fun book(id: String): BookEntity? = books.book(id)

    override suspend fun open(id: String) = books.open(id)

    override suspend fun chapters(bookId: String): List<ChapterEntity> = books.chapters(bookId)

    override suspend fun progress(bookId: String): ProgressEntity? = books.progress(bookId)

    override suspend fun chapterPayload(book: BookEntity, chapter: ChapterEntity): ChapterPayload =
        books.chapterPayload(book, chapter)

    override suspend fun saveProgress(bookId: String, chapterHref: String, ratio: Float) =
        books.saveProgress(bookId, chapterHref, ratio)
}

class ReaderSettingsAdapter(private val settings: SettingsStore) : ReaderSettingsPort {

    override val apiConfig: Flow<ApiConfig> get() = settings.apiConfig
    override val translationMode: Flow<TranslationMode> get() = settings.translationMode
    override val readingStyle: Flow<ReadingStyle> get() = settings.readingStyle
    override val playbackSettings: Flow<PlaybackSettings> get() = settings.playbackSettings
    override val speechSettings: Flow<SpeechSettings> get() = settings.speechSettings

    override suspend fun setTranslationMode(value: TranslationMode) {
        settings.setTranslationMode(value)
    }

    override suspend fun setReadingStyle(value: ReadingStyle) {
        settings.setReadingStyle(value)
    }

    override suspend fun setPlaybackSettings(value: PlaybackSettings) {
        settings.setPlaybackSettings(value)
    }
}

class ReaderTranslateAdapter(private val repository: TranslationRepository) : ReaderTranslatePort {

    override suspend fun cachedMap(
        bookId: String,
        chapterHref: String,
        config: ApiConfig,
        units: List<TranslateUnit>,
    ): Map<String, String> = repository.cachedMap(bookId, chapterHref, config, units)

    override fun translateChapter(
        bookId: String,
        chapterHref: String,
        units: List<TranslateUnit>,
        config: ApiConfig,
        contextByPid: Map<String, String>,
        genre: String?,
        sticky: Boolean,
    ): Flow<TranslationEvent> =
        repository.translateChapter(bookId, chapterHref, units, config, contextByPid, genre, sticky)

    override suspend fun translateOne(
        bookId: String,
        chapterHref: String,
        unit: TranslateUnit,
        config: ApiConfig,
        context: String?,
        genre: String?,
        force: Boolean,
    ): String = repository.translateOne(bookId, chapterHref, unit, config, context, genre, force)

    override suspend fun saveTranslation(
        bookId: String,
        chapterHref: String,
        unit: TranslateUnit,
        config: ApiConfig,
        text: String,
        pinned: Boolean,
    ): Boolean = repository.saveTranslation(bookId, chapterHref, unit, config, text, pinned)

    override suspend fun setPinned(
        bookId: String,
        chapterHref: String,
        pid: String,
        config: ApiConfig,
        pinned: Boolean,
    ) = repository.setPinned(bookId, chapterHref, pid, config, pinned)

    override fun polishChapter(
        bookId: String,
        chapterHref: String,
        config: ApiConfig,
        genre: String?,
    ): Flow<TranslationEvent> = repository.polishChapter(bookId, chapterHref, config, genre)

    override suspend fun classifyGenre(sample: String, config: ApiConfig): String =
        repository.classifyGenre(sample, config)
}

class ReaderVoiceAdapter(private val speech: SpeechHub) : ReaderVoicePort {

    override fun playerFor(settings: SpeechSettings, api: ApiConfig, playback: PlaybackSettings): SpeechPlayer =
        speech.playerFor(settings, api, playback)

    override fun endSession(player: SpeechPlayer) = speech.endSession(player)

}
