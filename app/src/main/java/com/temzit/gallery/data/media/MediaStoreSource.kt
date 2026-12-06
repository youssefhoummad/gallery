package com.temzit.gallery.data.media

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Singleton
class MediaStoreSource @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val resolver get() = context.contentResolver

    private val filesUri: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    private fun itemUri(id: Long, type: MediaType): Uri {
        val base = if (type == MediaType.VIDEO) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        }
        return ContentUris.withAppendedId(base, id)
    }

    /** Lightweight id+date+type snapshot of the library, in the requested order. */
    suspend fun querySnapshot(
        bucketIds: List<Long>? = null,
        rawQuery: String? = null,
        sort: MediaSort = MediaSort.DATE_DESC,
        favoritesOnly0: Boolean = false,
        mediaFilter0: MediaFilter = MediaFilter.ALL,
        excludeBuckets: Set<Long> = emptySet()
    ): List<IdDate> = withContext(Dispatchers.IO) {
        val (scope, query) = Scope.split(rawQuery)
        var favoritesOnly = favoritesOnly0 || scope == Scope.FAV
        var mediaFilter = mediaFilter0
        var scopeFrom = 0L; var scopeTo = Long.MAX_VALUE
        var useRange = false
        when {
            scope == Scope.SCREENS || scope == Scope.SELFIES || scope == Scope.PEOPLE -> mediaFilter = MediaFilter.IMAGES
            scope != null && scope.startsWith("range:") -> {
                mediaFilter = MediaFilter.IMAGES
                val p = scope.split(':'); scopeFrom = p[1].toLong(); scopeTo = p[2].toLong(); useRange = true
            }
        }
        val faceStore = if (scope == Scope.PEOPLE && com.temzit.gallery.faces.FaceFeature.ENABLED)
            try { com.temzit.gallery.faces.FaceScanner.store(context) } catch (_: Throwable) { null } else null
        val peopleIds: Set<Long>? = if (scope == Scope.PEOPLE) (try { faceStore?.peopleMediaIds() } catch (_: Throwable) { null } ?: emptySet()) else null
        if (favoritesOnly && Build.VERSION.SDK_INT < 29) return@withContext emptyList()
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
            MediaStore.Files.FileColumns.BUCKET_ID,
            MediaStore.Files.FileColumns.WIDTH,
            MediaStore.Files.FileColumns.HEIGHT
        )
        val dateRanges = if (query.isNullOrBlank()) null else DateQuery.parse(query)
        // People: a name typed in search also finds that person's photos.
        val personIds: Set<Long> = if (query.isNullOrBlank() || !com.temzit.gallery.faces.FaceFeature.ENABLED) emptySet()
            else try { com.temzit.gallery.faces.FaceScanner.store(context).mediaIdsByName(query).take(5000).toSet() } catch (_: Throwable) { emptySet() }
        var selection = when (mediaFilter) {
            MediaFilter.IMAGES -> "media_type = ?"
            MediaFilter.VIDEOS -> "media_type = ?"
            MediaFilter.ALL -> "(media_type = ? OR media_type = ?)"
        }
        val args = mutableListOf<String>()
        when (mediaFilter) {
            MediaFilter.IMAGES -> args += MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString()
            MediaFilter.VIDEOS -> args += MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
            MediaFilter.ALL -> {
                args += MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString()
                args += MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
            }
        }
        if (!bucketIds.isNullOrEmpty()) {
            selection += " AND bucket_id IN (" + bucketIds.joinToString(",") + ")"
        }
        if (excludeBuckets.isNotEmpty()) {
            selection += " AND bucket_id NOT IN (" + excludeBuckets.joinToString(",") + ")"
        }
        if (favoritesOnly) {
            selection += " AND is_favorite = 1"
        }
        if (scope == Scope.SELFIES) {
            // Stock camera apps save front-camera photos in the Camera folder; only those are read.
            selection += " AND ${MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME} = 'Camera'"
        }
        if (!query.isNullOrBlank()) {
            if (dateRanges == null) {
                // Name search matches the file name, the folder name, and people.
                val like = "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? OR ${MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME} LIKE ?"
                selection += if (personIds.isEmpty()) " AND ($like)"
                    else " AND ($like OR ${MediaStore.Files.FileColumns._ID} IN (${personIds.joinToString(",")}))"
                args += "%${query.trim()}%"
                args += "%${query.trim()}%"
            }
            // Date searches are filtered in Kotlin below: MediaProvider rejects date columns
            // inside a hand-built selection ("Invalid token date_taken").
        }
        // Screenshots: the name/folder/manual rule is the always-safe union base. It uses
        // no width/height, which some MediaProvider builds (MIUI) reject or silently
        // mishandle. The exact-screen-size rule runs as a separate best-effort query merged
        // below: if it throws or returns nothing, the base results stand, so the collection
        // can never regress to empty while named screenshots exist.
        val commonSelection = selection
        val commonArgs = ArrayList(args)
        var screensDimsSel: String? = null
        var screensDimsArgs: List<String> = emptyList()
        var shotBucketIds: Set<Long> = emptySet()
        if (scope == Scope.SCREENS) {
            val det = ScreenshotDetector(context)
            val manual = try { det.manualIds() } catch (_: Throwable) { emptySet<Long>() }
            // Screenshot folders are resolved to bucket ids in Kotlin (by folder name AND
            // by path, so DCIM/Screenshots matches even if the provider localizes the
            // folder name): some MediaProvider builds (MIUI) reject bucket_display_name
            // inside a hand-built selection, which silently emptied the collection.
            shotBucketIds = try { screenshotBuckets().map { it.first }.toSet() } catch (_: Throwable) { emptySet<Long>() }
            selection += " AND" + ScreensQuery.base(shotBucketIds, manual)
            ScreensQuery.dims(det.pairs)?.let { screensDimsSel = it.first; screensDimsArgs = it.second }
        }
        val order = when (sort) {
            MediaSort.DATE_DESC -> "${MediaStore.MediaColumns.DATE_TAKEN} DESC, ${MediaStore.MediaColumns._ID} DESC"
            MediaSort.DATE_ASC -> "${MediaStore.MediaColumns.DATE_TAKEN} ASC, ${MediaStore.MediaColumns._ID} ASC"
            MediaSort.NAME -> "${MediaStore.Files.FileColumns.DISPLAY_NAME} COLLATE NOCASE ASC, ${MediaStore.MediaColumns._ID} ASC"
            MediaSort.SIZE -> "${MediaStore.Files.FileColumns.SIZE} DESC, ${MediaStore.MediaColumns._ID} DESC"
        }
        val out = ArrayList<IdDate>(4096)
        val seen = HashSet<Long>()
        fun readRows(c: android.database.Cursor) {
            val idIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val dtIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_TAKEN)
            val daIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
            val mtIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            while (c.moveToNext()) {
                val id = c.getLong(idIx)
                if (!seen.add(id)) continue
                var taken = c.getLong(dtIx)
                if (taken <= 0L) taken = c.getLong(daIx) * 1000L
                val type = if (c.getInt(mtIx) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
                    MediaType.VIDEO else MediaType.IMAGE
                if (useRange && (taken < scopeFrom || taken >= scopeTo)) continue
                if (peopleIds != null && id !in peopleIds) continue
                if (dateRanges != null) {
                    val nm = c.getString(c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)) ?: ""
                    val inRange = dateRanges.any { taken >= it.from && taken < it.to }
                    if (!inRange && !nm.contains(query!!.trim(), ignoreCase = true) && id !in personIds) continue
                }
                out.add(IdDate(id, taken, type,
                    c.getInt(c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.WIDTH)),
                    c.getInt(c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.HEIGHT)),
                    c.getString(c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)) ?: "",
                    c.getString(c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)) ?: "",
                    c.getLong(c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_ID))))
            }
        }
        val cursor = try {
            resolver.query(filesUri, projection, selection, args.toTypedArray(), order)
        } catch (e: Exception) {
            if (scope == Scope.SCREENS) {
                // Last resort: file names only, no folder ids.
                resolver.query(filesUri, projection, commonSelection + " AND" + ScreensQuery.namesOnly(),
                    commonArgs.toTypedArray(), order)
            } else throw e
        }
        cursor?.use { readRows(it) }
        val dimsSel = screensDimsSel
        if (dimsSel != null) {
            try {
                resolver.query(filesUri, projection, commonSelection + " AND" + dimsSel,
                    (commonArgs + screensDimsArgs).toTypedArray(), order)?.use { readRows(it) }
            } catch (_: Exception) { /* provider rejects width/height: the base results stand */ }
        }
        if (scope == Scope.SELFIES) {
            val front = FrontCameraDetector(context).frontIds(out.map { it.id })
            out.retainAll { it.id in front }
        }
        if (scope == Scope.SCREENS) {
            val det = ScreenshotDetector(context)
            val manual = try { det.manualIds() } catch (_: Throwable) { emptySet<Long>() }
            out.retainAll { r ->
                if (r.id in manual || r.bucketId in shotBucketIds) true
                else try { det.keep(r.name, r.bucket, r.width, r.height, r.id) }
                catch (_: Throwable) { ScreenshotDetector.nameMatches(r.name, r.bucket) }
            }
        }
        if (scope == Scope.PEOPLE && peopleIds != null) {
            // Person order: by name (Arabic-aware), unnamed last; a person's photos newest first.
            try {
                val st = com.temzit.gallery.faces.FaceScanner.store(context)
                val ranks = HashMap<Long, Int>()
                st.people().sortedWith(com.temzit.gallery.faces.PeopleSort.comparator)
                    .forEachIndexed { i, p -> ranks[p.id] = i }
                val owner = st.mediaPersonBest()
                out.sortWith(compareBy({ ranks[owner[it.id]] ?: Int.MAX_VALUE }, { -it.dateTaken }, { -it.id }))
            } catch (_: Throwable) { }
        }
        // Items without DATE_TAKEN sort last in SQL; re-sort with the date-added fallback.
        // The people scope keeps its person order instead (the re-sort would wipe it).
        if (scope != Scope.PEOPLE) when (sort) {
            MediaSort.DATE_DESC -> out.sortWith(compareByDescending<IdDate> { it.dateTaken }.thenByDescending { it.id })
            MediaSort.DATE_ASC -> out.sortWith(compareBy<IdDate> { it.dateTaken }.thenBy { it.id })
            else -> {}
        }
        out
    }

    /** Smart collections for the Folders tab: count and a cover for each. */
    suspend fun queryCollections(excludeBuckets: Set<Long>): List<FolderInfo> = withContext(Dispatchers.IO) {
        listOf(Scope.SELFIES to -102L, Scope.PEOPLE to -103L, Scope.SCREENS to -104L, Scope.FAV to -101L).map { (s, id) ->
            val snap = try { querySnapshot(null, Scope.wrap(s, null), MediaSort.DATE_DESC, false, MediaFilter.ALL, excludeBuckets) } catch (_: Exception) { emptyList() }
            FolderInfo(
                bucketId = id, name = s, count = snap.size,
                coverUri = snap.firstOrNull()?.let { itemUri(it.id, it.type) },
                coverIsVideo = false, bucketIds = emptyList(), scope = s
            )
        }
    }

    /**
     * Screenshot folders as (bucketId, name), matched on the folder name AND on the file
     * path (DCIM/Screenshots, Pictures/Screenshots), so a provider that localizes
     * BUCKET_DISPLAY_NAME still matches through the path. Names only, no size columns.
     */
    private fun screenshotBuckets(): List<Pair<Long, String>> {
        val pathCol = if (Build.VERSION.SDK_INT >= 29)
            MediaStore.Files.FileColumns.RELATIVE_PATH else MediaStore.Files.FileColumns.DATA
        val out = LinkedHashMap<Long, String>()
        resolver.query(
            filesUri,
            arrayOf(MediaStore.Files.FileColumns.BUCKET_ID, MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME, pathCol),
            "media_type = ?", arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString()), null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: ""
                val path = c.getString(2) ?: ""
                if (ScreenshotDetector.nameMatches("", name) ||
                    path.contains("screenshot", ignoreCase = true) || path.contains("لقط"))
                    out[c.getLong(0)] = name
            }
        }
        return out.map { it.key to it.value }
    }

    /** Real counts behind the screenshots collection and the people order, for the diagnostics screen. */
    suspend fun diagnostics(excludeBuckets: Set<Long> = emptySet()): DiagReport = withContext(Dispatchers.IO) {
        fun count(sel: String, args: Array<String>): Int = try {
            resolver.query(filesUri, arrayOf(MediaStore.Files.FileColumns._ID), sel, args, null)?.use { it.count } ?: 0
        } catch (_: Exception) { -1 }
        val imgSel = "media_type = ?"
        val imgArgs = arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString())
        val det = ScreenshotDetector(context)
        val folders = try { queryFolders() } catch (_: Throwable) { emptyList() }
        val shotFolders = try { screenshotBuckets() } catch (_: Throwable) { emptyList() }
        val manual = try { det.manualIds() } catch (_: Throwable) { emptySet<Long>() }
        val people = try { com.temzit.gallery.faces.FaceScanner.store(context).people() } catch (_: Throwable) { null }
        val final = try {
            querySnapshot(null, Scope.wrap(Scope.SCREENS, null), MediaSort.DATE_DESC, false, MediaFilter.ALL, emptySet()).size
        } catch (_: Throwable) { -1 }
        // The count the collection screen actually loads (same function, same exclusions as the screen).
        val screen = try {
            querySnapshot(null, Scope.wrap(Scope.SCREENS, null), MediaSort.DATE_DESC, false, MediaFilter.ALL, excludeBuckets).size
        } catch (_: Throwable) { -1 }
        DiagReport(
            totalImages = count(imgSel, imgArgs),
            nameRule = count(imgSel + " AND" + ScreensQuery.namesOnly(), imgArgs),
            bucketRule = if (shotFolders.isEmpty()) 0 else count(
                imgSel + " AND bucket_id IN (" + shotFolders.joinToString(",") { it.first.toString() } + ")", imgArgs),
            buckets = shotFolders.map { f -> f.second to (folders.firstOrNull { it.bucketId == f.first }?.count ?: 0) },
            dimsRule = run {
                val d = ScreensQuery.dims(det.pairs)
                if (d == null) -1 else count(imgSel + " AND" + d.first, (imgArgs.toList() + d.second).toTypedArray())
            },
            screenPairs = det.pairs.joinToString(", ") { "${it.first}x${it.second}" },
            manual = manual.size,
            finalCount = final,
            screenCount = screen,
            excludedNames = if (excludeBuckets.isEmpty()) emptyList()
                else excludeBuckets.map { id -> folders.firstOrNull { it.bucketId == id }?.name ?: id.toString() },
            peopleTotal = people?.size ?: -1,
            peopleNamed = people?.count { it.name != null } ?: -1,
            topBuckets = folders.sortedByDescending { it.count }.take(8).map { it.name to it.count }
        )
    }

    /** Photos grouped by month or year, newest first; the cover is a favorite of the group, else a random photo. */
    suspend fun queryGroups(byYear: Boolean, excludeBuckets: Set<Long>): List<GroupInfo> = withContext(Dispatchers.IO) {
        val all = querySnapshot(null, null, MediaSort.DATE_DESC, false, MediaFilter.IMAGES, excludeBuckets)
        val favs: Set<Long> = try {
            querySnapshot(null, null, MediaSort.DATE_DESC, true, MediaFilter.IMAGES, excludeBuckets).map { it.id }.toHashSet()
        } catch (_: Exception) { emptySet() }
        val cal = java.util.Calendar.getInstance()
        val groups = LinkedHashMap<Int, MutableList<IdDate>>()
        for (e in all) {
            cal.timeInMillis = e.dateTaken
            val key = cal.get(java.util.Calendar.YEAR) * 100 + (if (byYear) 0 else cal.get(java.util.Calendar.MONTH) + 1)
            groups.getOrPut(key) { ArrayList() }.add(e)
        }
        groups.map { (key, list) ->
            val year = key / 100; val month = if (byYear) -1 else key % 100
            cal.clear(); cal.set(year, if (byYear) 0 else month - 1, 1, 0, 0, 0)
            val from = cal.timeInMillis
            if (byYear) cal.add(java.util.Calendar.YEAR, 1) else cal.add(java.util.Calendar.MONTH, 1)
            val cover = list.firstOrNull { it.id in favs } ?: list[java.util.Random(key.toLong()).nextInt(list.size)]
            GroupInfo(from, cal.timeInMillis, year, month, list.size, itemUri(cover.id, cover.type))
        }
    }

    /** Person id per photo plus each person's name and face thumbnail, for the people collection. */
    fun personGrouping(): Pair<Map<Long, Long>, Map<Long, Pair<String?, ByteArray?>>> {
        val st = com.temzit.gallery.faces.FaceScanner.store(context)
        return st.mediaPersonBest() to st.people().associate { it.id to (it.name to it.thumb) }
    }

    /** Full rows for a page of ids, preserving the given order. */
    suspend fun queryByIds(ids: List<Long>): List<MediaItem> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.BUCKET_ID,
            MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.WIDTH,
            MediaStore.Files.FileColumns.HEIGHT,
            MediaStore.Files.FileColumns.MIME_TYPE,
            "duration"
        ) + if (Build.VERSION.SDK_INT >= 29) arrayOf(MediaStore.MediaColumns.IS_FAVORITE) else emptyArray()
        val byId = HashMap<Long, MediaItem>(ids.size * 2)
        ids.chunked(400).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            resolver.query(
                filesUri, projection, "_id IN ($placeholders)",
                chunk.map { it.toString() }.toTypedArray(), null
            )?.use { c ->
                val idIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val dtIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_TAKEN)
                val daIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
                val mtIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val bIdIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_ID)
                val bNameIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
                val nameIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val wIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.WIDTH)
                val hIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.HEIGHT)
                val mimeIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val durIx = c.getColumnIndex("duration")
                val favIx = if (Build.VERSION.SDK_INT >= 29) c.getColumnIndex(MediaStore.MediaColumns.IS_FAVORITE) else -1
                while (c.moveToNext()) {
                    val id = c.getLong(idIx)
                    var taken = c.getLong(dtIx)
                    if (taken <= 0L) taken = c.getLong(daIx) * 1000L
                    val type = if (c.getInt(mtIx) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
                        MediaType.VIDEO else MediaType.IMAGE
                    byId[id] = MediaItem(
                        id = id,
                        uri = itemUri(id, type),
                        dateTaken = taken,
                        type = type,
                        durationMs = if (durIx >= 0 && !c.isNull(durIx)) c.getLong(durIx) else 0L,
                        bucketId = c.getLong(bIdIx),
                        bucketName = c.getString(bNameIx),
                        displayName = c.getString(nameIx),
                        size = if (c.isNull(sizeIx)) 0L else c.getLong(sizeIx),
                        width = if (c.isNull(wIx)) 0 else c.getInt(wIx),
                        height = if (c.isNull(hIx)) 0 else c.getInt(hIx),
                        mimeType = c.getString(mimeIx),
                        isFavorite = favIx >= 0 && !c.isNull(favIx) && c.getInt(favIx) != 0
                    )
                }
            }
        }
        ids.mapNotNull { byId[it] }
    }

    suspend fun queryFolders(): List<FolderInfo> = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.BUCKET_ID,
            MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_ADDED
        )
        val selection = "(media_type = ? OR media_type = ?)"
        val args = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        data class Acc(var count: Int, var latest: Long, var coverId: Long, var coverType: MediaType, var name: String)
        val map = LinkedHashMap<Long, Acc>()
        resolver.query(filesUri, projection, selection, args, "${MediaStore.MediaColumns.DATE_TAKEN} DESC, ${MediaStore.MediaColumns._ID} DESC")?.use { c ->
            val idIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val bIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_ID)
            val nIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
            val mIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val dIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_TAKEN)
            val aIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
            while (c.moveToNext()) {
                val bucket = c.getLong(bIx)
                val type = if (c.getInt(mIx) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
                    MediaType.VIDEO else MediaType.IMAGE
                // Same ordering as the photo grid: DATE_TAKEN, else DATE_ADDED. Items without
                // DATE_TAKEN (screenshots, downloads, saved copies) must still count as newest.
                var taken = c.getLong(dIx)
                if (taken <= 0L) taken = c.getLong(aIx) * 1000L
                val acc = map.getOrPut(bucket) {
                    Acc(0, Long.MIN_VALUE, 0L, MediaType.IMAGE, c.getString(nIx) ?: "")
                }
                acc.count++
                val rowId = c.getLong(idIx)
                if (taken > acc.latest || (taken == acc.latest && rowId > acc.coverId)) {
                    acc.latest = taken
                    acc.coverId = rowId
                    acc.coverType = type
                }
            }
        }
        // Folders sharing a display name are merged into one row later; give every bucket of such a
        // group the newest cover of the whole group.
        val newestByName = HashMap<String, Acc>()
        for ((bucket, acc) in map) {
            val key = acc.name.ifBlank { bucket.toString() }.lowercase()
            val best = newestByName[key]
            if (best == null || acc.latest > best.latest || (acc.latest == best.latest && acc.coverId > best.coverId)) newestByName[key] = acc
        }
        map.entries.map { (bucket, own) ->
            val acc = newestByName[own.name.ifBlank { bucket.toString() }.lowercase()]?.let { own.copy(latest = it.latest, coverId = it.coverId, coverType = it.coverType) } ?: own
            FolderInfo(
                bucketId = bucket,
                name = own.name.ifBlank { bucket.toString() },
                count = own.count,
                coverUri = if (acc.coverId != 0L) itemUri(acc.coverId, acc.coverType) else null,
                coverIsVideo = acc.coverType == MediaType.VIDEO
            )
        }.sortedByDescending { it.count }
    }

    /**
     * Resolves a URI handed in from another app (ACTION_VIEW / ACTION_SEND)
     * to a MediaItem. MediaStore URIs (content://media/...) and file paths
     * known to MediaStore resolve to full items (so the folder can be
     * swiped); anything else becomes a single ad-hoc item built from the
     * URI's metadata, with bucketId -1 (no folder context).
     */
    suspend fun resolveExternal(uri: Uri, typeHint: String?): MediaItem? = withContext(Dispatchers.IO) {
        // 1) MediaStore content uri: parse the id directly.
        if (uri.authority == "media" || (uri.authority ?: "").startsWith("com.android.providers.media")) {
            val id = runCatching { ContentUris.parseId(uri) }.getOrDefault(-1L)
            if (id >= 0) queryByIds(listOf(id)).firstOrNull()?.let { return@withContext it }
        }
        // 2) file:// path known to MediaStore.
        if (uri.scheme == "file") {
            uri.path?.let { path ->
                resolver.query(
                    filesUri, arrayOf(MediaStore.Files.FileColumns._ID),
                    "${MediaStore.Files.FileColumns.DATA} = ?", arrayOf(path), null
                )?.use { c ->
                    if (c.moveToFirst()) {
                        queryByIds(listOf(c.getLong(0))).firstOrNull()?.let { return@withContext it }
                    }
                }
            }
        }
        // 3) Ad-hoc single item.
        val mime = typeHint
            ?: runCatching { resolver.getType(uri) }.getOrNull()
            ?: uri.toString().substringAfterLast('.', "").let { ext ->
                android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase())
            }
        val type = when {
            mime?.startsWith("video/") == true -> MediaType.VIDEO
            mime?.startsWith("image/") == true -> MediaType.IMAGE
            else -> return@withContext null
        }
        var name: String? = null
        var size = 0L
        if (uri.scheme == "content") {
            runCatching {
                resolver.query(uri, null, null, null, null)?.use { c ->
                    val nIx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    val sIx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (c.moveToFirst()) {
                        if (nIx >= 0) name = c.getString(nIx)
                        if (sIx >= 0 && !c.isNull(sIx)) size = c.getLong(sIx)
                    }
                }
            }
        }
        if (name == null) name = uri.lastPathSegment
        MediaItem(
            id = -1L,
            uri = uri,
            dateTaken = System.currentTimeMillis(),
            type = type,
            durationMs = 0L,
            bucketId = -1L,
            bucketName = null,
            displayName = name,
            size = size,
            width = 0,
            height = 0,
            mimeType = mime
        )
    }

    /** Best-effort filesystem path; empty on newer Android when not available. */
    suspend fun resolvePath(item: MediaItem): String? = withContext(Dispatchers.IO) {
        try {
            resolver.query(
                filesUri, arrayOf(MediaStore.Files.FileColumns.DATA),
                "_id = ?", arrayOf(item.id.toString()), null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) { null }
    }


    sealed class EditOutcome {
        data class NeedsApproval(val sender: IntentSender) : EditOutcome()
        data object Done : EditOutcome()
        data object Failed : EditOutcome()
    }

    /** Prepares an edit (rename and/or date-taken). On API 30+ the system write
     *  consent dialog is required first; call [performEdit] after approval. */
    suspend fun editMedia(uri: Uri, newName: String?, newDateTaken: Long?): EditOutcome =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= 30) {
                return@withContext try {
                    EditOutcome.NeedsApproval(
                        MediaStore.createWriteRequest(resolver, listOf(uri)).intentSender
                    )
                } catch (e: Exception) { android.util.Log.w("EditMedia", "createWriteRequest failed", e); EditOutcome.Failed }
            }
            return@withContext try {
                if (performEdit(uri, newName, newDateTaken)) EditOutcome.Done else EditOutcome.Failed
            } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT == 29 && e is android.app.RecoverableSecurityException) {
                    EditOutcome.NeedsApproval(e.userAction.actionIntent.intentSender)
                } else EditOutcome.Failed
            } catch (_: Exception) { EditOutcome.Failed }
        }

    /** Same consent flow as editMedia, for the favorite flag. */
    suspend fun setFavorite(uri: Uri, favorite: Boolean): EditOutcome =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= 30) {
                return@withContext try {
                    EditOutcome.NeedsApproval(
                        MediaStore.createWriteRequest(resolver, listOf(uri)).intentSender
                    )
                } catch (e: Exception) { android.util.Log.w("EditMedia", "createWriteRequest failed", e); EditOutcome.Failed }
            }
            return@withContext try {
                if (performSetFavorite(uri, favorite)) EditOutcome.Done else EditOutcome.Failed
            } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT == 29 && e is android.app.RecoverableSecurityException) {
                    EditOutcome.NeedsApproval(e.userAction.actionIntent.intentSender)
                } else EditOutcome.Failed
            } catch (_: Exception) { EditOutcome.Failed }
        }

    suspend fun performSetFavorite(uri: Uri, favorite: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT < 29) return@withContext false
            try {
                val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, if (favorite) 1 else 0) }
                resolver.update(uri, values, null, null) > 0
            } catch (e: Exception) {
                android.util.Log.w("EditMedia", "favorite failed for $uri", e)
                false
            }
        }

    suspend fun performEdit(uri: Uri, newName: String?, newDateTaken: Long?): Boolean =
        withContext(Dispatchers.IO) {
            if (newName == null && newDateTaken == null) return@withContext true
            try {
                if (newName != null) {
                    val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
                    val n = resolver.update(uri, values, null, null)
                    if (n <= 0) { android.util.Log.w("EditMedia", "rename matched $n rows for $uri"); return@withContext false }
                }
                if (newDateTaken != null && !applyDateTaken(uri, newDateTaken)) return@withContext false
                true
            } catch (e: Exception) {
                android.util.Log.w("EditMedia", "edit failed for $uri", e)
                false
            }
        }

    /**
     * MediaProvider ignores writes to date_taken ("Ignoring mutation of datetaken"):
     * the value is read from the file's own metadata. So the date is written into the
     * file's EXIF (JPEG) and MediaStore then picks it up when it rescans the file.
     */
    private fun applyDateTaken(uri: Uri, millis: Long): Boolean {
        val mime = resolver.getType(uri)
        if (mime == "image/jpeg") {
            try {
                resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    val exif = androidx.exifinterface.media.ExifInterface(pfd.fileDescriptor)
                    val fmt = java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US)
                    val text = fmt.format(java.util.Date(millis))
                    val offMin = java.util.TimeZone.getDefault().getOffset(millis) / 60000
                    val off = String.format(java.util.Locale.US, "%s%02d:%02d",
                        if (offMin < 0) "-" else "+", Math.abs(offMin) / 60, Math.abs(offMin) % 60)
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL, text)
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME_DIGITIZED, text)
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME, text)
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, String.format(java.util.Locale.US, "%03d", millis % 1000))
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_OFFSET_TIME_ORIGINAL, off)
                    exif.saveAttributes()
                } ?: return false
            } catch (e: Exception) {
                android.util.Log.w("EditMedia", "EXIF write failed for $uri", e)
                return false
            }
        } else {
            try {
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DATE_TAKEN, millis) }, null, null)
            } catch (e: Exception) { android.util.Log.w("EditMedia", "date update failed", e) }
        }
        // Wait for MediaStore to pick the new date up (it rescans after the file is closed).
        var rescanned = false
        for (i in 0 until 20) {
            if (Math.abs((readDateTaken(uri) ?: -1L) - millis) < 2000) return true
            if (i == 4 && !rescanned) {
                rescanned = true
                try {
                    val path = resolvePathForUri(uri)
                    if (path != null) android.media.MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
                } catch (_: Exception) {}
            }
            Thread.sleep(300)
        }
        android.util.Log.w("EditMedia", "MediaStore did not pick up the new date for $uri")
        return false
    }

    private fun readDateTaken(uri: Uri): Long? = try {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_TAKEN), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    } catch (_: Exception) { null }

    private fun resolvePathForUri(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) { null }

    sealed class DeleteOutcome {
        data class NeedsApproval(val sender: IntentSender) : DeleteOutcome()
        data class Deleted(val count: Int) : DeleteOutcome()
        data object Failed : DeleteOutcome()
    }

    suspend fun delete(uris: List<Uri>): DeleteOutcome = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext DeleteOutcome.Deleted(0)
        if (Build.VERSION.SDK_INT >= 30) {
            return@withContext try {
                DeleteOutcome.NeedsApproval(MediaStore.createTrashRequest(resolver, uris, true).intentSender)
            } catch (_: Exception) { DeleteOutcome.Failed }
        }
        return@withContext try {
            var count = 0
            uris.forEach { count += resolver.delete(it, null, null) }
            DeleteOutcome.Deleted(count)
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT == 29 && e is android.app.RecoverableSecurityException) {
                DeleteOutcome.NeedsApproval(e.userAction.actionIntent.intentSender)
            } else DeleteOutcome.Failed
        } catch (_: Exception) { DeleteOutcome.Failed }
    }

    /** True when the system recycle bin (MediaStore trash) exists: Android 11+. */
    val trashSupported: Boolean get() = Build.VERSION.SDK_INT >= 30

    suspend fun queryTrashed(): List<MediaItem> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 30) return@withContext emptyList()
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_EXPIRES
        )
        val args = android.os.Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            putString(
                android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
                "media_type = ? OR media_type = ?"
            )
            putStringArray(
                android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                arrayOf(
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
                )
            )
            putString(
                android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                "date_modified DESC, _id DESC"
            )
        }
        val out = ArrayList<MediaItem>()
        try {
            resolver.query(filesUri, projection, args, null)?.use { c ->
                val idIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val mtIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val dtIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_TAKEN)
                val daIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
                val nameIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val mimeIx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val expIx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_EXPIRES)
                while (c.moveToNext()) {
                    val id = c.getLong(idIx)
                    val type = if (c.getInt(mtIx) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
                        MediaType.VIDEO else MediaType.IMAGE
                    var taken = c.getLong(dtIx)
                    if (taken <= 0L) taken = c.getLong(daIx) * 1000L
                    out.add(
                        MediaItem(
                            id = id, uri = itemUri(id, type), dateTaken = taken, type = type,
                            durationMs = 0L, bucketId = 0L, bucketName = null,
                            displayName = c.getString(nameIx),
                            size = if (c.isNull(sizeIx)) 0L else c.getLong(sizeIx),
                            width = 0, height = 0, mimeType = c.getString(mimeIx),
                            expiresAtMs = if (c.isNull(expIx)) 0L else c.getLong(expIx) * 1000L
                        )
                    )
                }
            }
        } catch (_: Exception) { }
        out
    }

    /** Restore (trash=false) from the bin. Needs the system approval dialog. */
    fun restoreRequest(uris: List<Uri>): IntentSender? =
        if (Build.VERSION.SDK_INT >= 30 && uris.isNotEmpty())
            try { MediaStore.createTrashRequest(resolver, uris, false).intentSender } catch (_: Exception) { null }
        else null

    /** Permanent delete from the bin. Needs the system approval dialog. */
    fun deleteForeverRequest(uris: List<Uri>): IntentSender? =
        if (Build.VERSION.SDK_INT >= 30 && uris.isNotEmpty())
            try { MediaStore.createDeleteRequest(resolver, uris).intentSender } catch (_: Exception) { null }
        else null
}
