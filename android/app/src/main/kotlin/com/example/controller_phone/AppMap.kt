package com.example.controller_phone

import org.json.JSONArray
import org.json.JSONObject

/** What to press on a screen: its text, or its view ID when it has no text. */
data class Press(val label: String?, val id: String?)

/** Pressing [press] on screen [from] opens screen [to]. Screens are known by their name. */
data class Step(val from: String, val press: Press, val to: String)

/** The known screens of one app and how to get between them. [about] says what a screen is for, where known. */
class AppMap(val app: String, steps: List<Step> = emptyList(), val about: Map<String, String> = emptyMap()) {
    private val known = LinkedHashMap<Pair<String, Press>, Step>()

    init {
        steps.forEach { add(it) }
    }

    val steps: List<Step> get() = known.values.toList()
    val screens: List<String> get() = steps.flatMap { listOf(it.from, it.to) }.distinct()

    /** A press leads to one place; recording it again replaces the old destination. */
    fun add(step: Step) {
        known[step.from to step.press] = step
    }

    /** The mapped screen called [name], ignoring case. */
    fun screenNamed(name: String): String? =
        screens.firstOrNull { it.equals(name.trim(), ignoreCase = true) }

    /** Fewest presses from [from] to [to]; empty when already there, null when there is no way. */
    fun path(from: String, to: String): List<Step>? {
        val cameBy = HashMap<String, Step?>().apply { put(from, null) }
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty()) {
            val here = queue.removeFirst()
            if (here == to) return generateSequence(cameBy[to]) { cameBy[it.from] }.toList().reversed()
            for (s in known.values) {
                if (s.from == here && s.to !in cameBy) {
                    cameBy[s.to] = s
                    queue.add(s.to)
                }
            }
        }
        return null
    }

    fun toJson(): String = JSONObject()
        .put("app", app)
        .put("steps", JSONArray(steps.map {
            JSONObject()
                .put("from", it.from)
                .put("label", it.press.label ?: JSONObject.NULL)
                .put("id", it.press.id ?: JSONObject.NULL)
                .put("to", it.to)
        }))
        .put("about", JSONObject(about))
        .toString(2)

    companion object {
        fun fromJson(json: String): AppMap {
            val o = JSONObject(json)
            val steps = o.getJSONArray("steps")
            fun JSONObject.text(key: String) = if (isNull(key)) null else getString(key)
            val about = o.optJSONObject("about") ?: JSONObject() // maps saved before this existed have none
            return AppMap(
                o.getString("app"),
                (0 until steps.length()).map { steps.getJSONObject(it) }.map {
                    Step(it.getString("from"), Press(it.text("label"), it.text("id")), it.getString("to"))
                },
                about.keys().asSequence().associateWith { about.getString(it) },
            )
        }
    }
}
