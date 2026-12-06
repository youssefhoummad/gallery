package com.temzit.gallery.data.media

/** Counts behind the screenshots collection and the people order; -1 means the query failed. */
data class DiagReport(
    val totalImages: Int,
    val nameRule: Int,
    val bucketRule: Int,
    val buckets: List<Pair<String, Int>>,
    val dimsRule: Int,
    val screenPairs: String,
    val manual: Int,
    val finalCount: Int,
    val screenCount: Int,
    val excludedNames: List<String>,
    val peopleTotal: Int,
    val peopleNamed: Int,
    val topBuckets: List<Pair<String, Int>>
)
