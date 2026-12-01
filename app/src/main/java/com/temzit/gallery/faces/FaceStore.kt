package com.temzit.gallery.faces

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PersonRow(val id: Long, val name: String?, val photos: Int, val thumb: ByteArray?)

/** Own SQLite file (faces.db), independent of the gallery database. Deleting it removes the feature's data. */
class FaceStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "faces.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE scanned(media_id INTEGER PRIMARY KEY)")
        db.execSQL("CREATE TABLE persons(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT)")
        db.execSQL(
            "CREATE TABLE faces(id INTEGER PRIMARY KEY AUTOINCREMENT, media_id INTEGER NOT NULL, taken INTEGER NOT NULL, " +
                "score REAL NOT NULL, emb BLOB NOT NULL, thumb BLOB NOT NULL, person_id INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX faces_person ON faces(person_id)")
        db.execSQL("CREATE INDEX faces_media ON faces(media_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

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
            "FROM persons p JOIN faces f ON f.person_id = p.id GROUP BY p.id HAVING n >= ? ORDER BY n DESC, p.id"
        readableDatabase.rawQuery(sql, arrayOf(minPhotos.toString())).use {
            while (it.moveToNext()) out.add(PersonRow(it.getLong(0), it.getString(1), it.getInt(2), it.getBlob(3)))
        }
        return out
    }

    fun person(id: Long): PersonRow? = people(1).firstOrNull { it.id == id }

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
