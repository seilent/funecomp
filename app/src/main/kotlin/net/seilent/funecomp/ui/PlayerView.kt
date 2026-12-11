package net.seilent.funecomp.ui

import androidx.compose.runtime.Immutable

@Immutable
data class PlayerView(
    val line: String = "",
    val version: String = "",
    val title: String = "",
    val value: String = "",
    val info: List<String> = emptyList(),
    val notes: Int = 0,
    val send: Boolean = false,
    val delete: Boolean = false,
    val cancelDownload: Boolean = false,
    val page: String = "",
    val built: String = "",
)
