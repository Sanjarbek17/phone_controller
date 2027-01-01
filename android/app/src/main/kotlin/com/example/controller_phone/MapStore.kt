package com.example.controller_phone

import java.io.File

/** One JSON file per app. */
class MapStore(private val dir: File) {
    private fun file(app: String) = File(dir, "$app.json")

    @Synchronized
    fun load(app: String): AppMap? = file(app).takeIf { it.exists() }?.let { AppMap.fromJson(it.readText()) }

    @Synchronized
    fun add(app: String, step: Step) {
        val map = load(app) ?: AppMap(app)
        map.add(step)
        dir.mkdirs()
        // Write aside then rename, so a crash can't leave half a map.
        val part = File(dir, "$app.part")
        part.writeText(map.toJson())
        check(part.renameTo(file(app))) { "could not save the map for $app" }
    }

    @Synchronized
    fun all(): List<AppMap> =
        dir.listFiles { f -> f.extension == "json" }.orEmpty().sorted().map { AppMap.fromJson(it.readText()) }
}
