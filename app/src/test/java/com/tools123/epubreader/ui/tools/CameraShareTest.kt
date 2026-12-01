package com.tools123.epubreader.ui.tools

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A camera app is handed a content URI for a file in the cache directory, so three separate files
 * have to agree: the directory the code writes into, the `<cache-path>` entry that backs
 * FileProvider, and the provider authority named in the manifest. When they drift apart,
 * FileProvider.getUriForFile throws `IllegalArgumentException: Failed to find configured root that
 * contains ...` and the screen dies before the camera opens.
 */
class CameraShareTest {

    private fun source(vararg parts: String): File {
        // The module directory is the working directory for unit tests; the other bases keep this
        // test useful when it is launched from the repository root.
        for (base in listOf(File("."), File("app"), File(".."))) {
            val candidate = File(base, parts.joinToString(File.separator))
            if (candidate.isFile) return candidate
        }
        throw IllegalStateException(
            "cannot find ${parts.joinToString("/")} starting from ${File(".").absolutePath}",
        )
    }

    @Test
    fun the_directory_captures_are_written_to_is_declared_for_the_file_provider() {
        val paths = source("src", "main", "res", "xml", "file_paths.xml").readText()
        val declared = Regex("""<cache-path[^>]*path="([^"]*)"""")
            .findAll(paths)
            .map { it.groupValues[1].trim('/') }
            .toList()
        assertTrue(
            "captures are shared through FileProvider, but file_paths.xml declares $declared",
            CAPTURE_DIR in declared,
        )
    }

    @Test
    fun the_authority_the_code_asks_for_is_the_one_the_manifest_declares() {
        val manifest = source("src", "main", "AndroidManifest.xml").readText()
        val provider = Regex("""<provider\b[^>]*android:name="androidx.core.content.FileProvider"[^>]*>""").find(manifest)?.value.orEmpty()
        val authority = Regex("""android:authorities="([^"]*)"""").find(provider)?.groupValues?.get(1)
        assertEquals("\${applicationId}$FILE_PROVIDER_AUTHORITY_SUFFIX", authority)
    }
}
