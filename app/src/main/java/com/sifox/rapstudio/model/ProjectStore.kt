package com.sifox.rapstudio.model

import com.sifox.rapstudio.audio.Native
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Projects on local storage: `<root>/<id>/project.json` plus `<root>/<id>/audio/`. */
class ProjectStore(private val root: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    data class Entry(val project: Project, val seconds: Int)

    fun dir(id: String) = File(root, id)
    fun audioDir(id: String) = File(dir(id), "audio").apply { mkdirs() }
    fun audioFile(id: String, name: String) = File(audioDir(id), name)
    fun newAudioName(prefix: String) = "${prefix}_${UUID.randomUUID().toString().take(12)}.wav"

    fun list(): List<Entry> = (root.listFiles() ?: emptyArray()).filter { it.isDirectory }.mapNotNull { d ->
        load(d.name)?.let { Entry(it, (it.endFrames / 48000).toInt()) }
    }.sortedByDescending { it.project.updated }

    fun load(id: String): Project? {
        for (n in listOf("project.json", "project.bak")) {
            val f = File(dir(id), n)
            if (f.exists()) runCatching { return json.decodeFromString<Project>(f.readText()) }
        }
        return null
    }

    /** Write to a temporary file, sync, then rename: a crash leaves either the old or the new project. */
    @Synchronized
    @Throws(IOException::class)
    fun save(p: Project) {
        val d = dir(p.id); if (!d.isDirectory && !d.mkdirs()) throw IOException("cannot create $d")
        val tmp = File(d, "project.tmp"); val cur = File(d, "project.json")
        FileOutputStream(tmp).use { it.write(json.encodeToString(Project.serializer(), p).toByteArray()); it.fd.sync() }
        if (cur.exists()) cur.copyTo(File(d, "project.bak"), overwrite = true)
        if (!tmp.renameTo(cur)) throw IOException("cannot replace $cur")
    }

    fun delete(id: String) { require(id.isNotBlank() && '/' !in id && id != ".."); dir(id).deleteRecursively() }

    fun duplicate(id: String, name: String): Project? {
        val p = load(id) ?: return null
        val c = p.copy(id = UUID.randomUUID().toString(), name = name, created = System.currentTimeMillis(), updated = System.currentTimeMillis())
        audioDir(id).copyRecursively(audioDir(c.id)); save(c); return c
    }

    /** Loads a project for editing: recovers an interrupted take and drops audio nothing refers to any more. */
    fun open(id: String): Project? {
        var p = load(id) ?: return null
        p.pending?.let { t ->
            val frames = Native.fileInfo(audioFile(id, t.file).path)?.get(0) ?: 0L
            p = p.copy(pending = null)
            if (frames - t.latency > 4800 && p.track(t.trackId) != null) p = Edits.addClip(p, t.trackId, t.file, t.start, frames - t.latency, t.latency.toLong())
            save(p)
        }
        val used = p.audioFiles
        audioDir(id).listFiles()?.forEach { if (it.name !in used) it.delete() }
        return p
    }
}
