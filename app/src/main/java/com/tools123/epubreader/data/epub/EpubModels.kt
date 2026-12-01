package com.tools123.epubreader.data.epub

data class EpubMetadata(
    val title: String?,
    val author: String?,
    val language: String?,
    val coverHref: String?,
)

data class ManifestItem(
    val id: String,
    val href: String,
    val mediaType: String,
    val properties: String = "",
)

data class SpineItem(
    val href: String,
    val mediaType: String,
)

data class TocEntry(
    val title: String?,
    val href: String,
    val level: Int,
)

data class OpfDocument(
    val metadata: EpubMetadata,
    val spine: List<SpineItem>,
    val manifest: List<ManifestItem>,
    val opfPath: String,
    val navPath: String?,
    val ncxPath: String?,
    val progression: String = "ltr",
)
