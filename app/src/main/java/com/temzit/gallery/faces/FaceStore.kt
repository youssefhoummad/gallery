package com.temzit.gallery.faces

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FaceRow(val id: Long, val personId: Long, val name: String?, val thumb: ByteArray)

class PersonRow(val id: Long, val name: String?, val photos: Int, val thumb: ByteArray?)

/** Own SQLite file (faces.db), independent of the gallery database. Deleting it removes the feature's data. */
class FaceStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "faces.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE scanned(media_id INTEGER PRIMARY KEY)")
        db.execSQL("CREATE TABLE persons(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT)")
        db.execSQL(
            "CREATE TABLE faces(id INTEGER PRIMARY KEY AUTOINCREMENT, media_id INTEGER NOT NULL, taken INTEGER NOT NULL, " +
                "score REAL NOT NULL, emb BLOB NOT NULL, thumb BLOB NOT NULL, person_id INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX faces_person ON faces(person_id)")
        db.execSQL("CREATE INDEX faces_media ON faces(media_id)")
        db.execSQL(BLOCKED_SQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL(BLOCKED_SQL)
    }

    fun scannedIds(): Set<Long> {
        val s = HashSet<Long>()
        readableDatabase.rawQuery("SELECT media_id FROM scanned", null).use { while (it.moveToNext()) s.add(it.getLong(0)) }
        return s
    }

    fun markScanned(mediaId: Long) {
        writableDatabase.insertWithOnConflict("scanned", null, ContentValues().apply { put("media_id", mediaId) }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun newPerson(): Long = writableDatabase.insert("persons", null, ContentValues().apply { putNull("name") })

    fun addFace(mediaId: Long, taken: Long, r: FaceResult, personId: Long) {
        writableDatabase.insert("faces", null, ContentValues().apply {
            put("media_id", mediaId); put("taken", taken); put("score", r.score)
            put("emb", toBytes(r.embedding)); put("thumb", r.thumb); put("person_id", personId)
        })
    }

    /** Sum of embeddings and count per person, to restart incremental clustering. */
    fun centroids(): Map<Long, Pair<FloatArray, Int>> {
        val m = HashMap<Long, Pair<FloatArray, Int>>()
        readableDatabase.rawQuery("SELECT person_id, emb FROM faces", null).use {
            while (it.moveToNext()) {
                val id = it.getLong(0); val e = fromBytes(it.getBlob(1))
                val cur = m[id]
                if (cur == null) m[id] = Pair(e.copyOf(), 1)
                else { for (i in e.indices) cur.first[i] += e[i]; m[id] = Pair(cur.first, cur.second + 1) }
            }
        }
        return m
    }

    /** People that appear in at least [minPhotos] photos, largest first. */
    fun people(minPhotos: Int = 2): List<PersonRow> {
        val out = ArrayList<PersonRow>()
        val sql = "SELECT p.id, p.name, COUNT(DISTINCT f.media_id) AS n, " +
            "(SELECT thumb FROM faces WHERE person_id = p.id ORDER BY score DESC, id LIMIT 1) " +
            "FROM persons p JOIN faces f ON f.person_id = p.id GROUP BY p.id HAVING n >= ${minPhotos.toInt()} ORDER BY n DESC, p.id"
        readableDatabase.rawQuery(sql, null).use {
            while (it.moveToNext()) out.add(PersonRow(it.getLong(0), it.getString(1), it.getInt(2), it.getBlob(3)))
        }
        return out
    }

    fun person(id: Long): PersonRow? {
        // One row, not the whole people list (that query builds a thumbnail for every person).
        var row: PersonRow? = null
        readableDatabase.rawQuery(
            "SELECT p.id, p.name, COUNT(DISTINCT f.media_id) AS n, " +
                "(SELECT thumb FROM faces WHERE person_id = p.id ORDER BY score DESC, id LIMIT 1) " +
                "FROM persons p LEFT JOIN faces f ON f.person_id = p.id WHERE p.id = ? GROUP BY p.id",
            arrayOf(id.toString())
        ).use {
            if (it.moveToNext()) row = PersonRow(it.getLong(0), it.getString(1), it.getInt(2), it.getBlob(3))
        }
        return row
    }

    fun rename(id: Long, name: String?) {
        writableDatabase.update("persons", ContentValues().apply { if (name.isNullOrBlank()) putNull("name") else put("name", name.trim()) }, "id = ?", arrayOf(id.toString()))
    }

    /** Media ids with this person, newest first. */
    fun mediaOf(personId: Long): List<Long> {
        val out = ArrayList<Long>()
        readableDatabase.rawQuery(
            "SELECT media_id FROM faces WHERE person_id = ? GROUP BY media_id ORDER BY MAX(taken) DESC, media_id DESC",
            arrayOf(personId.toString())
        ).use { while (it.moveToNext()) out.add(it.getLong(0)) }
        return out
    }

    // ---- user corrections. They live in faces.db, so they survive rescans and restarts. ----

    /** Unit-length embeddings of people the user deleted: new faces that match one are not grouped again. */
    fun blockedCentroids(): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        readableDatabase.rawQuery("SELECT emb FROM blocked", null).use { while (it.moveToNext()) out.add(fromBytes(it.getBlob(0))) }
        return out
    }

    /** Deletes people (their faces too) and remembers them so they do not come back on the next scan. */
    fun deletePeople(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) {
                val c = centroids().get(id)
                if (c != null) {
                    var n = 0.0; for (v in c.first) n += v * v
                    val inv = (1.0 / Math.sqrt(n.coerceAtLeast(1e-12))).toFloat()
                    db.insert("blocked", null, ContentValues().apply { put("emb", toBytes(FloatArray(c.first.size) { c.first[it] * inv })) })
                }
                db.delete("faces", "person_id = ?", arrayOf(id.toString()))
                db.delete("persons", "id = ?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Joins [others] into [target]. A name already on [target] wins; otherwise the first name found is kept. */
    fun mergePeople(target: Long, others: Collection<Long>) {
        val src = others.filter { it != target }
        if (src.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            var name: String? = null
            db.rawQuery("SELECT name FROM persons WHERE id = ?", arrayOf(target.toString())).use { if (it.moveToFirst()) name = it.getString(0) }
            for (id in src) {
                if (name.isNullOrBlank()) db.rawQuery("SELECT name FROM persons WHERE id = ?", arrayOf(id.toString())).use { if (it.moveToFirst()) name = it.getString(0) }
                db.execSQL("UPDATE faces SET person_id = ? WHERE person_id = ?", arrayOf<Any>(target, id))
                db.delete("persons", "id = ?", arrayOf(id.toString()))
            }
            if (!name.isNullOrBlank()) db.execSQL("UPDATE persons SET name = ? WHERE id = ?", arrayOf<Any>(name!!, target))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Faces found in one photo, with the person each was assigned to. */
    fun facesOfMedia(mediaId: Long): List<FaceRow> {
        val out = ArrayList<FaceRow>()
        readableDatabase.rawQuery(
            "SELECT f.id, f.person_id, p.name, f.thumb FROM faces f LEFT JOIN persons p ON p.id = f.person_id WHERE f.media_id = ? ORDER BY f.id",
            arrayOf(mediaId.toString())
        ).use { while (it.moveToNext()) out.add(FaceRow(it.getLong(0), it.getLong(1), it.getString(2), it.getBlob(3))) }
        return out
    }

    /** The user says this face is not that person (or not a face): drop it from the photo. */
    fun deleteFace(faceId: Long) {
        val db = writableDatabase
        db.delete("faces", "id = ?", arrayOf(faceId.toString()))
        db.execSQL("DELETE FROM persons WHERE id NOT IN (SELECT DISTINCT person_id FROM faces)")
    }

    /** The face is real but belongs to someone else: move it out of this person into its own new, unnamed person. */
    fun detachFace(faceId: Long) {
        val db = writableDatabase
        val pid = newPerson()
        db.execSQL("UPDATE faces SET person_id = ? WHERE id = ?", arrayOf<Any>(pid, faceId))
        db.execSQL("DELETE FROM persons WHERE id NOT IN (SELECT DISTINCT person_id FROM faces)")
    }

    /** Photos of people whose name contains [q]; used by search. */
    fun mediaIdsByName(q: String): Set<Long> {
        val t = q.trim()
        if (t.isEmpty()) return emptySet()
        val out = HashSet<Long>()
        val like = "%" + t.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        readableDatabase.rawQuery(
            "SELECT DISTINCT f.media_id FROM faces f JOIN persons p ON p.id = f.person_id WHERE p.name LIKE ? ESCAPE '\\'",
            arrayOf(like)
        ).use { while (it.moveToNext()) out.add(it.getLong(0)) }
        return out
    }

    /** Photos that show a person who appears in at least two photos. */
    fun peopleMediaIds(): Set<Long> {
        val out = HashSet<Long>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT media_id FROM faces WHERE person_id IN " +
                "(SELECT person_id FROM faces GROUP BY person_id HAVING COUNT(DISTINCT media_id) >= 2)", null
        ).use { while (it.moveToNext()) out.add(it.getLong(0)) }
        return out
    }

    /** For each photo, the person of its best-scoring face. */
    fun mediaPersonBest(): Map<Long, Long> {
        val out = HashMap<Long, Long>()
        readableDatabase.rawQuery("SELECT media_id, person_id, MAX(score) FROM faces GROUP BY media_id", null)
            .use { while (it.moveToNext()) out[it.getLong(0)] = it.getLong(1) }
        return out
    }

    /** Photos with exactly one detected face. */
    fun singleFaceMediaIds(): Set<Long> {
        val out = HashSet<Long>()
        readableDatabase.rawQuery("SELECT media_id FROM faces GROUP BY media_id HAVING COUNT(*) = 1", null)
            .use { while (it.moveToNext()) out.add(it.getLong(0)) }
        return out
    }

    fun faceCount(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM faces", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    /** Forget photos that no longer exist in MediaStore. */
    fun prune(existing: Set<Long>) {
        val db = writableDatabase
        val gone = scannedIds().filter { it !in existing }
        if (gone.isEmpty()) return
        db.beginTransaction()
        try {
            for (id in gone) {
                db.delete("faces", "media_id = ?", arrayOf(id.toString()))
                db.delete("scanned", "media_id = ?", arrayOf(id.toString()))
            }
            db.execSQL("DELETE FROM persons WHERE id NOT IN (SELECT DISTINCT person_id FROM faces)")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    companion object {
        private const val BLOCKED_SQL = "CREATE TABLE IF NOT EXISTS blocked(id INTEGER PRIMARY KEY AUTOINCREMENT, emb BLOB NOT NULL)"
        fun toBytes(f: FloatArray): ByteArray {
            val b = ByteBuffer.allocate(f.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in f) b.putFloat(v)
            return b.array()
        }
        fun fromBytes(b: ByteArray): FloatArray {
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(b.size / 4) { bb.getFloat() }
        }
    }
}
