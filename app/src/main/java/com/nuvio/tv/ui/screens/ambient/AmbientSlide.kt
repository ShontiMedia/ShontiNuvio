package com.nuvio.tv.ui.screens.ambient

data class AmbientSlide(
    val id: String,
    val title: String,
    val backdropUrl: String,
    val logoUrl: String?,
    /** Hebrew app: our Hebrew title logo (XRDB "shonti" profile), tried before [logoUrl]. */
    val hebrewLogoUrl: String? = null,
    val genres: List<String>
)
