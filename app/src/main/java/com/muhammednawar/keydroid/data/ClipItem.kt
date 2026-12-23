package com.muhammednawar.keydroid.data

data class ClipItem(
    val id: Long,
    val content: String,
    val category: ClipCategory,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long
)

data class TextReplacementItem(
    val id: Long,
    val shortcut: String,
    val phrase: String
)
