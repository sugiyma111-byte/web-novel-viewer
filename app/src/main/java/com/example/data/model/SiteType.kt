package com.example.data.model

enum class SiteType(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val homeUrl: String
) {
    NAROU(
        id = "narou",
        displayName = "小説家になろう",
        shortLabel = "なろう",
        homeUrl = "https://syosetu.com/"
    ),
    HAMELN(
        id = "hameln",
        displayName = "ハーメルン",
        shortLabel = "ハーメルン",
        homeUrl = "https://syosetu.org/"
    ),
    KAKUYOMU(
        id = "kakuyomu",
        displayName = "カクヨム",
        shortLabel = "カクヨム",
        homeUrl = "https://kakuyomu.jp/"
    );

    companion object {
        fun fromId(id: String): SiteType = entries.firstOrNull { it.id == id } ?: NAROU
    }
}

enum class ReadingStatus(val id: String, val label: String) {
    UNREAD("unread", "積読"),
    READING("reading", "読書中"),
    COMPLETED("completed", "読了");

    companion object {
        fun fromId(id: String): ReadingStatus = entries.firstOrNull { it.id == id } ?: UNREAD
    }
}
