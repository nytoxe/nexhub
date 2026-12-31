package com.redsnap.app.data

import android.graphics.Bitmap
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** Où la photo a été transmise. RedSnap ne sait jamais si l'envoi à un ami a eu lieu ensuite. */
enum class HandoffTarget { SNAPCHAT, GALLERY, OTHER }

data class HistoryItem(
    val id: String,
    val createdAt: Long,
    val edit: Edit,
    val handoff: HandoffTarget?,
    val snap: File,
    val thumbnail: File,
    val source: File,
)

/**
 * Dernières photos préparées, dans le stockage privé de l'app :
 * `history/<id>/{snap.jpg, thumb.jpg, source}` et un index JSON.
 * L'image finale n'existe qu'ici : c'est aussi elle qui est partagée, sans copie supplémentaire.
 */
class HistoryStore(filesDir: File, private val processor: ImageProcessor) {
    private val root = File(filesDir, "history")
    private val index = AtomicFile(File(filesDir, "history.json"))

    @Synchronized
    fun load(): List<HistoryItem> {
        val text = try {
            index.readFully().decodeToString()
        } catch (_: IOException) {
            return emptyList()
        }
        return try {
            val array = JSONArray(text)
            (0 until array.length()).map { fromJson(array.getJSONObject(it)) }.filter { it.snap.isFile }
        } catch (_: JSONException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    @Synchronized
    @Throws(IOException::class)
    fun add(snap: Bitmap, source: File, edit: Edit): HistoryItem {
        val item = item(UUID.randomUUID().toString(), System.currentTimeMillis(), edit, null)
        val dir = item.snap.parentFile!!
        try {
            if (!dir.mkdirs()) throw IOException("Création du dossier impossible")
            processor.writeJpeg(snap, item.snap)
            val thumb = Bitmap.createScaledBitmap(snap, THUMB_WIDTH, THUMB_WIDTH / 9 * 16, true)
            processor.writeJpeg(thumb, item.thumbnail, quality = 85)
            source.copyTo(item.source)
            save(listOf(item) + load())
        } catch (e: IOException) {
            dir.deleteRecursively()
            throw e
        }
        return item
    }

    @Synchronized
    @Throws(IOException::class)
    fun markHandedOff(id: String, target: HandoffTarget) =
        save(load().map { if (it.id == id) it.copy(handoff = target) else it })

    @Synchronized
    @Throws(IOException::class)
    fun delete(id: String) = save(load().filter { it.id != id })

    @Synchronized
    @Throws(IOException::class)
    fun clear() = save(emptyList())

    /** Enregistre l'index puis supprime les dossiers qui n'y figurent plus. */
    private fun save(items: List<HistoryItem>) {
        val kept = items.take(MAX_ITEMS)
        val out = index.startWrite()
        try {
            out.write(JSONArray(kept.map(::toJson)).toString().encodeToByteArray())
            index.finishWrite(out)
        } catch (e: IOException) {
            index.failWrite(out)
            throw e
        }
        val ids = kept.mapTo(HashSet()) { it.id }
        root.listFiles()?.filter { it.name !in ids }?.forEach(File::deleteRecursively)
    }

    private fun item(id: String, createdAt: Long, edit: Edit, handoff: HandoffTarget?): HistoryItem {
        val dir = File(root, id)
        return HistoryItem(
            id, createdAt, edit, handoff,
            snap = File(dir, "snap.jpg"), thumbnail = File(dir, "thumb.jpg"), source = File(dir, "source"),
        )
    }

    private fun toJson(item: HistoryItem) = JSONObject()
        .put("id", item.id)
        .put("createdAt", item.createdAt)
        .put("format", item.edit.format.name)
        .put("quarterTurns", item.edit.quarterTurns)
        .put("crop", JSONArray(item.edit.crop.run { listOf(left, top, right, bottom) }.map(Float::toDouble)))
        .put("handoff", item.handoff?.name)

    private fun fromJson(json: JSONObject): HistoryItem {
        val crop = json.getJSONArray("crop")
        fun side(i: Int) = crop.getDouble(i).toFloat()
        return item(
            id = json.getString("id"),
            createdAt = json.getLong("createdAt"),
            edit = Edit(
                crop = NormRect(side(0), side(1), side(2), side(3)),
                quarterTurns = json.getInt("quarterTurns"),
                format = SnapFormat.valueOf(json.getString("format")),
            ),
            handoff = json.optString("handoff").takeIf(String::isNotEmpty)?.let(HandoffTarget::valueOf),
        )
    }

    companion object {
        const val MAX_ITEMS = 12
        private const val THUMB_WIDTH = 270
    }
}
