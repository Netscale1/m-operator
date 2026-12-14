package com.moperator.media

import com.moperator.audio.TRACKS
import com.moperator.json.JSONObject
import com.moperator.platform.File
import com.moperator.platform.name
import com.moperator.platform.nameWithoutExtension
import com.moperator.platform.readText
import com.moperator.platform.writeText

/** A saved song. [tracks] holds each track's clip id (or null); [clips] is what can't be deleted. */
class ProjectInfo(val id: String, val name: String, val modified: Long, val tracks: List<String?>) {
    val clips get() = tracks.filterNotNull().toSet()
}

/** Projects are one JSON file each: the song plus a name. */
class ProjectStore(private val root: File) {
    init {
        root.mkdirs()
    }

    fun list(): List<ProjectInfo> = root.listFiles()?.filter { f -> f.name.endsWith(".json") }.orEmpty()
        .mapNotNull { read(it) }
        .sortedByDescending { it.modified }

    fun clipsInUse(): Set<String>? {
        val files = root.listFiles()?.filter { f -> f.name.endsWith(".json") } ?: return null
        val keep = mutableSetOf<String>()
        for (file in files) keep += read(file, requireClipInventory = true)?.clips ?: return null
        return keep
    }

    private fun read(f: File, requireClipInventory: Boolean = false): ProjectInfo? = runCatching {
        val o = JSONObject(f.readText())
        val song = JSONObject(o.getString("song"))
        val tracks = song.getJSONArray("tracks")
        if (requireClipInventory) require(tracks.length() == TRACKS)
        val clips = (0 until tracks.length()).map {
            val track = tracks.getJSONObject(it)
            if (requireClipInventory) require(track.opt("clip") is String)
            track.optString("clip").ifEmpty { null }
        }
        ProjectInfo(f.nameWithoutExtension, o.optString("name", f.nameWithoutExtension), f.lastModified(), clips)
    }.getOrNull()

    fun load(id: String): String? = runCatching {
        JSONObject(File(root, "$id.json").readText()).getString("song")
    }.getOrNull()

    fun nameOf(id: String): String = runCatching {
        JSONObject(File(root, "$id.json").readText()).optString("name", id)
    }.getOrDefault(id)

    fun save(id: String, name: String, songJson: String) {
        val o = JSONObject()
        o.put("name", name)
        o.put("song", songJson)
        val tmp = File(root, "$id.tmp")
        tmp.writeText(o.toString())
        check(tmp.renameTo(File(root, "$id.json"))) { "Could not save project" }
    }

    fun delete(id: String) {
        File(root, "$id.json").delete()
    }

    fun freshName(): String {
        val used = list().map { it.name }.toSet()
        if ("Untitled" !in used) return "Untitled"
        var n = 2
        while ("Untitled $n" in used) n++
        return "Untitled $n"
    }
}
