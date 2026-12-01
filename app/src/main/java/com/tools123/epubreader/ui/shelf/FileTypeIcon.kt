package com.tools123.epubreader.ui.shelf

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.BookFormats
import com.tools123.epubreader.ui.design.Tools123Icons
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource

@Composable
internal fun DeviceFileIcon(name: String, modifier: Modifier = Modifier) {
    val ext = name.substringAfterLast('.', "").lowercase()
    val format = when (ext) {
        "doc", "odt", "rtf" -> BookFormat.DOCX
        "xls", "ods", "csv", "tsv" -> BookFormat.XLSX
        "ppt", "odp" -> BookFormat.PPTX
        else -> BookFormats.fromFileName(name)
    }
    val symbol = when (ext) {
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "svg", "heic" -> Tools123Icons.image
        "zip", "7z", "rar", "gz", "tar" -> Tools123Icons.compress
        "mp4", "mkv", "avi", "mov", "webm" -> Tools123Icons.playCircle
        "kt", "java", "js", "py", "css", "xml" -> Tools123Icons.code
        else -> null
    }
    if (symbol != null) Icon(painterResource(symbol), null, modifier, tint = MaterialTheme.colorScheme.primary)
    else FileTypeIcon(format, modifier)
}

private data class FileTypeIconSpec(
    val badge: String,
    val accent: Color,
)

internal fun fileTypeBadge(format: BookFormat?): String = when {
    format?.isWordDocument == true -> "W"
    format == BookFormat.PDF -> "PDF"
    format?.isEbook == true -> format.name
    (format == BookFormat.XLSX || format == BookFormat.CSV) -> "X"
    format == BookFormat.PPTX -> "P"
    format == BookFormat.HTML -> "<>"
    format == BookFormat.JSON -> "{}"
    format == BookFormat.MARKDOWN -> "MD"
    format == BookFormat.TXT -> "TXT"
    else -> "FILE"
}

private fun fileTypeSpec(format: BookFormat?): FileTypeIconSpec = when {
    format?.isWordDocument == true -> FileTypeIconSpec("W", Color(0xFF2B6CB0))
    format == BookFormat.PDF -> FileTypeIconSpec("PDF", Color(0xFFC24B4B))
    format?.isEbook == true -> FileTypeIconSpec(format.name, Color(0xFF218C82))
    (format == BookFormat.XLSX || format == BookFormat.CSV) -> FileTypeIconSpec("X", Color(0xFF2F8F5B))
    format == BookFormat.PPTX -> FileTypeIconSpec("P", Color(0xFFD2763A))
    format == BookFormat.HTML -> FileTypeIconSpec("<>", Color(0xFF7B61A8))
    format == BookFormat.JSON -> FileTypeIconSpec("{}", Color(0xFFB18435))
    format == BookFormat.MARKDOWN -> FileTypeIconSpec("MD", Color(0xFF557A9B))
    format == BookFormat.TXT -> FileTypeIconSpec("TXT", Color(0xFF6B7280))
    else -> FileTypeIconSpec("FILE", Color(0xFF64748B))
}

@Composable
internal fun FileTypeIcon(
    format: BookFormat?,
    modifier: Modifier = Modifier,
) {
    val asset = FileTypeSvg.asset(format)
    if (asset != null) {
        SvgAssetIcon(asset, modifier)
        return
    }
    val spec = fileTypeSpec(format)
    val paper = MaterialTheme.colorScheme.surface
    val fold = MaterialTheme.colorScheme.surfaceVariant
    val lines = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            // The assets in assets/file-icons draw the sheet at 180..844 x 64..960 of a 1024 frame, so
            // the fallback is drawn in that same frame: a markdown or unknown row then costs the
            // same size and sits in the same place as the PDF row next to it, instead of filling the
            // box and reading as an oversized icon.
            val k = size.width / 1024f
            scale(k, k, pivot = Offset.Zero) {
                drawRoundRect(
                    color = paper,
                    topLeft = Offset(180f, 64f),
                    size = Size(664f, 896f),
                    cornerRadius = CornerRadius(56f, 56f),
                )
                val foldPath = Path().apply {
                    moveTo(620f, 64f)
                    lineTo(844f, 288f)
                    lineTo(620f, 288f)
                    close()
                }
                drawPath(foldPath, fold)
                drawRect(lines, Offset(236f, 176f), Size(348f, 72f))
                drawRect(lines, Offset(236f, 304f), Size(460f, 40f))
            }
        }
        val badgeWidth = if (spec.badge.length > 2) 18.dp else 14.dp
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(badgeWidth)
                .height(17.dp)
                .background(spec.accent, RoundedCornerShape(3.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = spec.badge,
                color = Color.White,
                fontSize = if (spec.badge.length > 2) 6.sp else 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SvgAssetIcon(asset: String, modifier: Modifier) {
    val context = LocalContext.current
    val icon = remember(asset) { SvgIconCache.load(context, asset) }
    val picture = icon.picture
    val paths = icon.paths
    Canvas(modifier.fillMaxSize()) {
        val sx = size.width / picture.width
        val sy = size.height / picture.height
        scale(sx, sy, pivot = Offset.Zero) {
            paths.forEach { (path, color) -> drawPath(path, color) }
        }
        val native = drawContext.canvas.nativeCanvas
        picture.labels.forEach { label ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = label.color
                textSize = label.size * sy
                textAlign = if (label.middle) Paint.Align.CENTER else Paint.Align.LEFT
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            native.drawText(label.text, label.x * sx, label.y * sy, paint)
        }
    }
}

/**
 * One file read and one path parse per icon, kept for the life of the process. A list composes a new
 * row for every file that scrolls into view, so parsing the icon again for each of them would be
 * work on the scroll path - the same reason the list draws a badge instead of decoding a cover.
 */
private object SvgIconCache {

    /** Paths are only ever drawn, so one instance serves every row of that file type. */
    data class Icon(
        val picture: FileTypeSvgPicture,
        val paths: List<Pair<Path, Color>>,
    )

    private val cached = HashMap<String, Icon>()
    private val lock = Any()

    fun load(context: Context, asset: String): Icon = synchronized(lock) {
        cached[asset] ?: context.assets.open(asset).bufferedReader().use { it.readText() }
            .let(FileTypeSvg::parse)
            .let { picture ->
                Icon(
                    picture = picture,
                    paths = picture.paths.map { shape ->
                        PathParser().parsePathString(shape.data).toPath() to Color(shape.color)
                    },
                )
            }
            .also { cached[asset] = it }
    }
}
