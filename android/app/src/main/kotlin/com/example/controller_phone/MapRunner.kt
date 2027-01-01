package com.example.controller_phone

/** What [MapRunner] needs from the phone. */
interface Phone {
    /** The screen now, or null while it can't be read. */
    fun screen(): Screen?
    fun press(node: ScreenNode): Boolean
    fun scrollForward(node: ScreenNode): Boolean
    /** Opens the app on its first screen, wherever it was before. */
    fun openFresh(app: String): Boolean
    fun sleep(ms: Long)
}

/** Follows a recorded map. It only presses what the map says, and stops when a screen is unexpected. */
class MapRunner(private val phone: Phone) {
    class Failed(message: String) : Exception(message)

    fun goTo(map: AppMap, screenName: String) {
        val target = map.screenNamed(screenName)
            ?: throw Failed("The map has no screen called \"$screenName\".")
        val before = phone.screen()?.window
        if (!phone.openFresh(map.app)) throw Failed("Could not open ${map.app}.")
        // The old page stays readable until the app reopens; only a new window is the fresh start.
        val start = waitFor(LAUNCH_MS) { it.app == map.app && it.window != before && it.name in map.screens }?.name
            ?: throw Failed("The app opened on a screen that is not in the map: ${seen()}.")
        val path = map.path(start, target)
            ?: throw Failed("The map has no way from \"$start\" to \"$target\".")
        for (step in path) {
            pressOn(map.app, step)
            waitFor(STEP_MS) { it.app == map.app && it.name == step.to }
                ?: throw Failed("Expected \"${step.to}\" after pressing ${step.press.shown()}, but got ${seen()}.")
        }
    }

    private fun pressOn(app: String, step: Step) {
        // The list may still be filling in, so give the element a moment before scrolling for it.
        var screen = waitFor(APPEAR_MS) { on(app, step, it) && ScreenReader.findPress(it.root, step.press) != null }
            ?: phone.screen()
        var scrolls = 0
        while (screen != null && on(app, step, screen)) {
            val node = ScreenReader.findPress(screen.root, step.press)
            if (node != null) {
                if (phone.press(node)) return
                break
            }
            val list = ScreenReader.findScrollable(screen.root)
            if (list == null || scrolls++ >= MAX_SCROLLS || !phone.scrollForward(list)) break
            phone.sleep(SCROLL_MS)
            screen = phone.screen()
        }
        throw Failed("Could not press ${step.press.shown()} on \"${step.from}\"; now on ${seen()}.")
    }

    private fun on(app: String, step: Step, screen: Screen) = screen.app == app && screen.name == step.from

    private fun waitFor(timeoutMs: Long, ok: (Screen) -> Boolean): Screen? {
        var waited = 0L
        while (true) {
            phone.screen()?.let { if (ok(it)) return it }
            if (waited >= timeoutMs) return null
            phone.sleep(POLL_MS)
            waited += POLL_MS
        }
    }

    private fun seen() = phone.screen()?.let { "\"${it.name}\" (${it.app})" } ?: "an unreadable screen"
    private fun Press.shown() = "\"${label ?: id}\""

    private companion object {
        const val POLL_MS = 150L
        const val LAUNCH_MS = 8000L
        const val STEP_MS = 5000L
        const val APPEAR_MS = 1200L
        const val SCROLL_MS = 500L
        const val MAX_SCROLLS = 30
    }
}
