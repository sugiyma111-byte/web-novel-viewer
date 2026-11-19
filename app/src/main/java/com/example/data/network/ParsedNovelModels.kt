package com.example.data.network

import com.example.data.model.SiteType

data class NovelUrlMatch(
    val siteType: SiteType,
    val workId: String,
    val canonicalWorkUrl: String,
    val host: String,
    val episodeRemoteId: String? = null
)

data class ParsedEpisodeSummary(
    val episodeNumber: Int,
    val remoteId: String,
    val chapterTitle: String,
    val title: String,
    val url: String,
    val publishedAt: String = ""
)

data class ParsedWorkToc(
    val siteType: SiteType,
    val siteWorkId: String,
    val canonicalUrl: String,
    val title: String,
    val author: String,
    val synopsis: String,
    val isShortStory: Boolean,
    val episodes: List<ParsedEpisodeSummary>,
    val inlineShortStoryContent: ParsedEpisodeContent? = null
)

data class ParsedEpisodeContent(
    val title: String = "",
    val preface: String = "",
    val body: String = "",
    val afterword: String = ""
)
