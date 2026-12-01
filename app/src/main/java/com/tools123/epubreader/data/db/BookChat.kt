package com.tools123.epubreader.data.db

import androidx.room.*

@Entity(tableName = "book_chat_turns",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["bookId", "sessionId"])])
data class BookChatTurn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: String, val sessionId: String, val question: String, val answer: String? = null
)

data class BookChatSummary(val sessionId: String, val title: String)

@Dao
interface BookChatDao {
    @Insert suspend fun append(turn: BookChatTurn): Long
    @Query("UPDATE book_chat_turns SET answer = :answer WHERE id = :id")
    suspend fun finish(id: Long, answer: String)
    @Query("SELECT * FROM book_chat_turns WHERE bookId = :book AND sessionId = :session ORDER BY id")
    suspend fun turns(book: String, session: String): List<BookChatTurn>
    @Query("""SELECT opening.sessionId, opening.question AS title FROM book_chat_turns AS opening
        JOIN (SELECT MIN(id) AS startId, MAX(id) AS lastId FROM book_chat_turns WHERE bookId = :book GROUP BY sessionId) AS sessions
        ON opening.id = sessions.startId ORDER BY sessions.lastId DESC""")
    suspend fun sessions(book: String): List<BookChatSummary>
    @Query("DELETE FROM book_chat_turns WHERE bookId = :book AND sessionId = :session")
    suspend fun deleteSession(book: String, session: String)
    @Transaction
    suspend fun deleteSessions(book: String, selected: Set<String>) {
        selected.forEach { deleteSession(book, it) }
    }
    @Query("DELETE FROM book_chat_turns WHERE bookId = :book")
    suspend fun clear(book: String)
}
