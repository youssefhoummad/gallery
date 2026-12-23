package com.temzit.gallery.faces

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DecodeFormat
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/** Incremental background scan: finds faces in new photos and groups them by person (cosine similarity). */
object FaceScanner {
    data class State(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val failed: Boolean = false)

    val state = MutableStateFlow(State())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    @Volatile private var store: FaceStore? = null
    @Volatile private var engineInstance: FaceEngine? = null

    private const val PREFS = "faces"
    private const val KEY_ENABLED = "enabled"
    private const val DECODE = 1280
    private const val ASSIGN_COSINE = 0.42f
    private const val MIN_FACE_SCORE = 0.8f
    private const val MIN_FACE_PX = 40f

    fun store(context: Context): FaceStore =
        store ?: synchronized(this) { store ?: FaceStore(context.applicationContext).also { store = it } }

    /**
     * One engine for the process. Building it reads the two bundled models (the recognition
     * model alone is ~10 MB) and creates ONNX sessions that were never closed, so a new one
     * per scan meant loading everything again on every app start.
     */
    private fun engine(context: Context): FaceEngine =
        engineInstance ?: synchronized(this) {
            engineInstance ?: FaceEngine(context.applicationContext).also { engineInstance = it }
        }

    private fun hasPermission(c: Context): Boolean {
        val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    }

    /** The user opened the People screen once, so keep the scan going on later launches. */
    fun enable(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, true).apply()
        start(context)
    }

    fun resumeIfEnabled(context: Context) {
        if (!FaceFeature.ENABLED) return
        if (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)) start(context)
    }

    @Synchronized
    fun start(context: Context) {
        android.util.Log.i("FaceScanner", "start enabled=${FaceFeature.ENABLED} active=${job?.isActive} perm=${hasPermission(context)}")
        if (!FaceFeature.ENABLED || job?.isActive == true || !hasPermission(context)) return
        val app = context.applicationContext
        state.value = State(running = true)
        job = scope.launch {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try { run(app) } catch (t: Throwable) {
                android.util.Log.w("FaceScanner", "scan stopped", t)
                state.value = state.value.copy(running = false, failed = true)
                return@launch
            }
            state.value = state.value.copy(running = false)
            android.util.Log.i("FaceScanner", "scan done faces=${store(app).faceCount()} people=${store(app).people().size}")
        }
    }

    private fun run(app: Context) {
        val st = store(app)
        val eng = engine(app)
        val all = queryImages(app)
        st.prune(all.map { it.first }.toSet())
        val seen = st.scannedIds()
        val todo = all.filter { it.first !in seen }
        android.util.Log.i("FaceScanner", "scan start images=${all.size} todo=${todo.size}")
        state.value = State(running = true, done = 0, total = todo.size)
        val cent = HashMap<Long, Pair<FloatArray, Int>>(st.centroids())
        val blocked = st.blockedCentroids()
        var done = 0
        for ((id, taken) in todo) {
            try { scanOne(app, eng, st, cent, blocked, id, taken) } catch (t: Throwable) {
                if (t is OutOfMemoryError) throw t
                android.util.Log.w("FaceScanner", "skip $id", t)
            }
            st.markScanned(id)
            done++
            if (done % 5 == 0 || done == todo.size) state.value = State(running = true, done = done, total = todo.size)
        }
    }

    private fun queryImages(app: Context): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        val proj = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT)
        app.contentResolver.query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), proj, null, null, MediaStore.Images.Media._ID + " DESC")?.use {
            while (it.moveToNext()) {
                val w = it.getInt(3); val h = it.getInt(4)
                if (w in 1..119 || h in 1..119) continue
                var t = it.getLong(1)
                if (t <= 0) t = it.getLong(2) * 1000
                out.add(Pair(it.getLong(0), t))
            }
        }
        return out
    }

    private fun scanOne(app: Context, engine: FaceEngine, st: FaceStore, cent: HashMap<Long, Pair<FloatArray, Int>>, blocked: List<FloatArray>, id: Long, taken: Long) {
        val uri: Uri = ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), id)
        val bmp: Bitmap = Glide.with(app).asBitmap().load(uri)
            .override(DECODE, DECODE).downsample(DownsampleStrategy.AT_MOST)
            .format(DecodeFormat.PREFER_ARGB_8888).diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true)
            .submit().get()
        try {
            val dets = engine.detect(bmp)
            android.util.Log.i("FaceScanner", "image $id ${bmp.width}x${bmp.height} detections=${dets.size} best=${dets.firstOrNull()?.score}")
            for (d in dets) {
                if (d.score < MIN_FACE_SCORE || minOf(d.w, d.h) < MIN_FACE_PX) continue
                val r = engine.embed(bmp, d)
                if (blocked.any { b -> var dot = 0f; for (i in b.indices) dot += b[i] * r.embedding[i]; dot >= ASSIGN_COSINE }) continue
                val pid = assign(st, cent, r.embedding)
                st.addFace(id, taken, r, pid)
            }
        } finally { /* Glide owns the bitmap; no recycle */ }
    }

    private fun assign(st: FaceStore, cent: HashMap<Long, Pair<FloatArray, Int>>, e: FloatArray): Long {
        var best = -1L; var bestSim = -1f
        for ((pid, c) in cent) {
            var dot = 0f; var n = 0f
            for (i in e.indices) { dot += e[i] * c.first[i]; n += c.first[i] * c.first[i] }
            val sim = dot / sqrt(n.coerceAtLeast(1e-9f))
            if (sim > bestSim) { bestSim = sim; best = pid }
        }
        android.util.Log.i("FaceScanner", "assign bestSim=$bestSim best=$best persons=${cent.size} e0=${e[0]} e1=${e[1]}")
        if (best != -1L && bestSim >= ASSIGN_COSINE) {
            val c = cent[best]!!
            for (i in e.indices) c.first[i] += e[i]
            cent[best] = Pair(c.first, c.second + 1)
            return best
        }
        val pid = st.newPerson()
        cent[pid] = Pair(e.copyOf(), 1)
        return pid
    }
}
