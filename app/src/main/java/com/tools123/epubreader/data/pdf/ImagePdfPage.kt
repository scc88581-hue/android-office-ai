package com.tools123.epubreader.data.pdf

import android.net.Uri
import java.io.File

sealed class ImagePdfPage {
    data class Content(val uri: Uri) : ImagePdfPage()
    data class Local(val file: File) : ImagePdfPage()
}
