package com.cwoc.app.data.local.entity

/**
 * Minimal (id, title) projection of a chit for pickers and title autocomplete.
 * Avoids loading the full 82-column entity (including email bodies) when
 * only identity and title are needed.
 */
data class ChitIdTitle(
    val id: String,
    val title: String?
)
