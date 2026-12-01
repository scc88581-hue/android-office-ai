package com.tools123.epubreader.data.library

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CsvWorkbookPreviewTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun rejectsOversizedFilesAndCellCountsBeforeCreatingAPreview() {
        val source = temp.newFile("large.csv")
        java.io.RandomAccessFile(source, "rw").use { it.setLength(8_000_001) }
        assertThrows(CsvPreviewLimitExceeded::class.java) { CsvWorkbookPreview.create(temp.root, source) }
        source.writeText("1,2,3\n".repeat(66_667))
        assertThrows(CsvPreviewLimitExceeded::class.java) { CsvWorkbookPreview.create(temp.root, source) }
        assertFalse(File(temp.root, "csv-previews").exists())
    }

    @Test fun previewPreservesCellsAndOnlyRemovesOwnedFiles() {
        val source = temp.newFile("source.CSV")
        val text = "城市,编号,备注\r\n上海,0012,\"一,二\""
        source.writeText(text)
        val first = CsvWorkbookPreview.create(temp.root, source)
        java.util.zip.ZipFile(first).use { zip ->
            assertNotNull(zip.getEntry("xl/styles.xml"))
        }
        val second = CsvWorkbookPreview.create(temp.root, source)
        val orphan = File(first.parentFile, "preview-old.xlsx").apply { writeText("") }
        CsvWorkbookPreview.cleanOrphans(temp.root)
        assertFalse(orphan.exists())
        assertEquals(listOf("上海", "0012", "一,二"), ConversionDocuments.sheetRows(first, 1)[1])
        CsvWorkbookPreview.release(first)
        assertFalse(first.exists())
        assertTrue(second.exists())
        CsvWorkbookPreview.release(second)
        assertEquals(text, source.readText())
    }
}
