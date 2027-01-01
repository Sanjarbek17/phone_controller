package com.example.controller_phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppMapTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun step(from: String, label: String, to: String) = Step(from, Press(label, null), to)
    private val map = AppMap("app", listOf(
        step("Home", "Display", "Display"),
        step("Display", "Advanced", "Advanced"),
        step("Advanced", "Up", "Display"),
        step("Home", "Shortcut", "Advanced"),
        step("Advanced", "Fonts", "Fonts"),
    ))

    @Test
    fun findsTheShortestPath() {
        assertEquals(listOf("Shortcut", "Fonts"), map.path("Home", "Fonts")!!.map { it.press.label })
        assertEquals(emptyList<Step>(), map.path("Home", "Home"))
        assertNull(map.path("Fonts", "Home"))
    }

    @Test
    fun savesMergesAndLoads() {
        val store = MapStore(tmp.root.resolve("maps"))
        assertNull(store.load("app"))
        store.add("app", step("Home", "Display", "Old"))
        store.add("app", step("Home", "Display", "Display"))
        store.add("app", Step("Home", Press(null, "app:id/gear"), "Gear"))
        assertEquals(
            listOf(step("Home", "Display", "Display"), Step("Home", Press(null, "app:id/gear"), "Gear")),
            store.load("app")!!.steps,
        )
        assertEquals(listOf("app"), store.all().map { it.app })
    }

    // ── Recording ────────────────────────────────────────────────────────────

    private fun screen(app: String, name: String, vararg rows: String, scrollable: Boolean = false, window: Int = 1) =
        Screen(app, name, ScreenNode(scrollable = scrollable, children = rows.map {
            ScreenNode(clickable = true, children = listOf(ScreenNode(text = it)))
        }), window)

    @Test
    fun recordsOnlyPressesThatOpenAnotherScreenOfTheSameApp() {
        val steps = mutableListOf<Step>()
        val r = MapRecorder { _, s -> steps.add(s) }
        r.onSettled(screen("app", "Home"))
        r.onPress("app", Press("Display", null)); r.onSettled(screen("app", "Display"))
        r.onPress("app", Press("Night mode", null)); r.onSettled(screen("app", "Display")) // a switch
        r.onSettled(screen("app", "Home")) // system back: must not be blamed on the switch
        r.onPress("app", Press("Help", null)); r.onSettled(screen("browser", "Help"))
        r.onPress("app", Press("Late", null)); r.onSettled(screen("browser", "Other")) // press from another app
        assertEquals(listOf(step("Home", "Display", "Display")), steps)
    }

    // ── Following ────────────────────────────────────────────────────────────

    /** Screens as pages of rows; pressing a row follows [links]. */
    private class FakePhone(
        val pages: Map<String, List<List<String>>>,
        val links: Map<String, String>,
        val make: (String, Array<String>, Boolean, Int) -> Screen,
    ) : Phone {
        var at = "elsewhere"; var page = 0; var window = 1; val pressed = mutableListOf<String>()
        private var reopensIn = 0 // the real phone keeps showing the old page for a moment
        override fun screen(): Screen? {
            val rows = pages[at] ?: return null
            return make(at, rows[page].toTypedArray(), rows.size > 1, window)
        }
        override fun press(node: ScreenNode): Boolean {
            val label = node.children.first().text!!
            pressed.add(label); at = links.getValue(label); page = 0; window++
            return true
        }
        override fun scrollForward(node: ScreenNode): Boolean {
            if (page + 1 >= pages.getValue(at).size) return false
            page++; return true
        }
        override fun openFresh(app: String): Boolean { reopensIn = 3; return true }
        override fun sleep(ms: Long) {
            if (reopensIn > 0 && --reopensIn == 0) { at = "Home"; page = 0; window++ }
        }
    }

    private fun phone(pages: Map<String, List<List<String>>>, links: Map<String, String>) =
        FakePhone(pages, links) { name, rows, scroll, window ->
            screen("app", name, *rows, scrollable = scroll, window = window)
        }

    private val route = AppMap("app", listOf(step("Home", "Display", "Display"), step("Display", "Fonts", "Fonts")))

    private fun failure(p: FakePhone, to: String): String {
        try { MapRunner(p).goTo(route, to) } catch (e: MapRunner.Failed) { return e.message!! }
        fail("should have failed"); return ""
    }

    @Test
    fun followsTheMapAndScrollsToWhatItNeeds() {
        val p = phone(
            mapOf("Home" to listOf(listOf("Display size", "Wi-Fi"), listOf("Display")), "Display" to listOf(listOf("Fonts")), "Fonts" to listOf(listOf())),
            mapOf("Display" to "Display", "Fonts" to "Fonts"),
        )
        MapRunner(p).goTo(route, "fonts")
        assertEquals("Fonts", p.at)
        assertEquals(listOf("Display", "Fonts"), p.pressed)
    }

    @Test
    fun startsOverWhenThePageIsAlreadyOpen() {
        val p = phone(
            mapOf("Home" to listOf(listOf("Display")), "Display" to listOf(listOf("Fonts")), "Fonts" to listOf(listOf())),
            mapOf("Display" to "Display", "Fonts" to "Fonts"),
        )
        repeat(2) { MapRunner(p).goTo(route, "Fonts") }
        assertEquals(listOf("Display", "Fonts", "Display", "Fonts"), p.pressed)
    }

    @Test
    fun stopsAtAnUnexpectedScreen() {
        val p = phone(
            mapOf("Home" to listOf(listOf("Display")), "Popup" to listOf(listOf("Fonts"))),
            mapOf("Display" to "Popup"),
        )
        assertTrue(failure(p, "Fonts").contains("Popup"))
        assertEquals(listOf("Display"), p.pressed)
    }

    @Test
    fun pressesNothingWhenTheRowIsGoneOrTheScreenIsUnknown() {
        val p = phone(mapOf("Home" to listOf(listOf("Display size"))), emptyMap())
        assertTrue(failure(p, "Fonts").contains("Could not press \"Display\""))
        assertTrue(failure(p, "Nowhere").contains("Nowhere"))
        assertEquals(emptyList<String>(), p.pressed)
    }

    @Test
    fun remembersWhatScreensAreForAlsoWhenTheMapGrows() {
        val store = MapStore(tmp.root.resolve("described"))
        store.add("a", Step("Home", Press("Sound", null), "Sound"))
        assertEquals(listOf("Nowhere"), store.describe("a", mapOf("Sound" to "How loud it is", "Nowhere" to "x")))
        store.add("a", Step("Home", Press("Display", null), "Display"))
        assertEquals(mapOf("Sound" to "How loud it is"), store.load("a")!!.about)
        assertEquals(2, store.load("a")!!.steps.size)
    }

    @Test
    fun readsMapsSavedWithoutDescriptions() {
        assertEquals(emptyMap<String, String>(), AppMap.fromJson("""{"app":"a","steps":[]}""").about)
    }
}
