package com.tools123.epubreader.data.library

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileRecycleBinTest {
    @get:Rule val temp=TemporaryFolder()
    private fun setup():Triple<File,File,FileRecycleBin> {
        val docs=temp.newFolder("docs");val vault=temp.newFolder("vault")
        return Triple(docs,vault,FileRecycleBin(vault,listOf(docs)))
    }
    private fun rejects(action:()->Unit) {
        try { action();fail("Expected refusal") } catch(e:Exception) { /* expected */ }
    }
    @Test fun moveSurvivesRestartAndRestoresOriginalBytes() {
        val (docs,vault,bin)=setup();val original=File(docs,"book.pdf").apply { writeText("original content") }
        val hash=sha256(original);val row=bin.move(original)
        assertFalse(original.exists());assertEquals(hash,sha256(File(vault,"${row.id}.bin")))
        val restarted=FileRecycleBin(vault,listOf(docs));assertEquals(1,restarted.rows().size)
        val restored=restarted.restore(row.id).second
        assertEquals(original,restored);assertEquals(hash,sha256(restored));assertTrue(restarted.rows().isEmpty())
    }
    @Test fun collisionNeverOverwritesNewFile() {
        val (docs,_,bin)=setup();val original=File(docs,"book.pdf").apply { writeText("old") }
        val row=bin.move(original);original.writeText("new")
        val restored=bin.restore(row.id).second
        assertEquals("new",original.readText());assertEquals("old",restored.readText())
        assertEquals("book (restored 1).pdf",restored.name)
    }
    @Test fun staleHashMissingKeeperAndSameFileAreRefused() {
        val (docs,_,bin)=setup();val original=File(docs,"a.txt").apply { writeText("one") }
        val keeper=File(docs,"b.txt").apply { writeText("one") }
        rejects { bin.move(original,expected="stale",keeper=keeper) }
        rejects { bin.move(original,keeper=original) }
        keeper.delete();rejects { bin.move(original,keeper=keeper) }
        assertEquals("one",original.readText());assertTrue(bin.rows().isEmpty())
    }
    @Test fun secondOppositeMoveCannotRemoveLastCopy() {
        val (docs,_,bin)=setup();val a=File(docs,"a.txt").apply { writeText("same") }
        val b=File(docs,"b.txt").apply { writeText("same") }
        bin.move(a,keeper=b);rejects { bin.move(b,keeper=a) };assertTrue(b.exists())
    }
    @Test fun corruptedRecoveryIsRetainedAndOutsideRootRefused() {
        val (docs,vault,bin)=setup();val original=File(docs,"a.txt").apply { writeText("valid") }
        val row=bin.move(original);val payload=File(vault,"${row.id}.bin");payload.writeText("damaged")
        rejects { bin.restore(row.id) };assertTrue(payload.exists());assertEquals(1,bin.rows().size)
        val outside=temp.newFile("outside.txt");rejects { bin.move(outside) };assertTrue(outside.exists())
    }
    @Test fun linkedRestoreHasIdempotentReceiptUntilDatabaseReconciled() {
        val (docs,_,bin)=setup();val original=File(docs,"a.txt").apply { writeText("book") }
        val row=bin.move(original,listOf("book-id"));val restored=bin.restore(row.id).second
        assertTrue(bin.row(row.id).state.startsWith("restored:"))
        assertEquals(restored,bin.restore(row.id).second);assertEquals(1,docs.listFiles()!!.size)
        bin.purge(row.id);assertTrue(restored.exists())
    }
    @Test fun oldEntriesNeverExpireOnListingOrRestart() {
        val (docs,vault,bin)=setup();val original=File(docs,"old.txt").apply { writeText("keep forever") }
        val row=bin.move(original)
        val metadata=File(vault,"${row.id}.json")
        metadata.writeText(org.json.JSONObject(metadata.readText()).put("at",1L).toString())
        val restarted=FileRecycleBin(vault,listOf(docs))
        assertEquals(1L,restarted.rows().single().at)
        assertEquals("keep forever",restarted.restore(row.id).second.readText())
    }
}
