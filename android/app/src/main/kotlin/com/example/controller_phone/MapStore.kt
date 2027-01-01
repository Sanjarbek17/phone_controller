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
        save(map)
    }

    /** Adds to what the screens of [app] are for. Returns the names in [about] that are not on the map. */
    @Synchronized
    fun describe(app: String, about: Map<String, String>): List<String> {
        val map = checkNotNull(load(app)) { "there is no map for $app" }
        val (known, unknown) = about.keys.partition { it in map.screens }
        save(AppMap(app, map.steps, map.about + about.filterKeys { it in known }))
        return unknown
    }

    private fun save(map: AppMap) {
        dir.mkdirs()
        // Write aside then rename, so a crash can't leave half a map.
        val part = File(dir, "${map.app}.part")
        part.writeText(map.toJson())
        check(part.renameTo(file(map.app))) { "could not save the map for ${map.app}" }
    }

    @Synchronized
    fun all(): List<AppMap> =
        dir.listFiles { f -> f.extension == "json" }.orEmpty().sorted().map { AppMap.fromJson(it.readText()) }
}
