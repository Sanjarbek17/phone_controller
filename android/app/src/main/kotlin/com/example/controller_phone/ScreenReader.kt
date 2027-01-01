package com.example.controller_phone

/** Screen rectangle in device pixels. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * Plain copy of one accessibility node. Keeping it free of Android types lets [ScreenReader] be
 * unit-tested on the JVM; [source] carries the real node so it can be pressed afterwards.
 */
class ScreenNode(
    val text: String? = null,
    val description: String? = null,
    val id: String? = null,
    val visible: Boolean = true,
    val enabled: Boolean = true,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val selected: Boolean = false,
    /** null when the node has no on/off state. */
    val checked: Boolean? = null,
    val bounds: Box = Box(0, 0, 0, 0),
    val source: Any? = null,
    val children: List<ScreenNode> = emptyList(),
) {
    var parent: ScreenNode? = null
        private set

    init {
        for (c in children) c.parent = this
    }

    /** The node's own words: its text, or its description when it has no text. */
    val ownLabel: String?
        get() = text?.trim()?.takeIf { it.isNotEmpty() }
            ?: description?.trim()?.takeIf { it.isNotEmpty() }

    /** Pressable nodes own the text inside them (a settings row owns its title and summary). */
    val ownsContent: Boolean get() = clickable || editable
}

/** One thing on the screen a person would point at. */
data class ScreenElement(
    val type: String,
    val label: String,
    /** Other text inside the same element, e.g. the summary under a settings title. */
    val detail: String,
    val id: String?,
    val pressable: Boolean,
    val enabled: Boolean,
    val selected: Boolean,
    val checked: Boolean?,
    val bounds: Box,
)

/** One readable screen of an app. [window] is different for every window the phone opens. */
class Screen(val app: String, val title: String, val root: ScreenNode, val window: Int) {
    /** How maps know this screen: its window title, or its first text when it has none. */
    val name: String? by lazy {
        title.trim().ifEmpty { null }
            ?: ScreenReader.elements(root).firstOrNull { it.type == "text" }?.label
    }
}

object ScreenReader {
    /** Every visible element, top of the tree first. */
    fun elements(root: ScreenNode): List<ScreenElement> =
        mutableListOf<ScreenElement>().also { collect(root, it) }

    private fun collect(node: ScreenNode, out: MutableList<ScreenElement>) {
        if (node.visible) {
            if (node.ownsContent) {
                val inside = mutableListOf<ScreenNode>()
                contentOf(node, inside)
                val words = (listOf(node) + inside).mapNotNull { it.ownLabel }.distinct()
                val checked = node.checked ?: inside.firstNotNullOfOrNull { it.checked }
                out.add(
                    element(
                        node,
                        type = when {
                            node.editable -> "input"
                            checked != null -> "switch"
                            else -> "button"
                        },
                        label = words.firstOrNull() ?: "",
                        detail = words.drop(1).joinToString(", "),
                        checked = checked,
                    )
                )
            } else if (node.scrollable) {
                out.add(element(node, "list", node.ownLabel ?: "", "", node.checked))
            } else if (node.ownLabel != null && !isOwned(node)) {
                out.add(element(node, "text", node.ownLabel!!, "", node.checked))
            }
        }
        for (c in node.children) collect(c, out)
    }

    /** Visible descendants that belong to [node], i.e. not to another pressable inside it. */
    private fun contentOf(node: ScreenNode, out: MutableList<ScreenNode>) {
        for (c in node.children) {
            if (c.ownsContent) continue
            if (c.visible) out.add(c)
            contentOf(c, out)
        }
    }

    private fun isOwned(node: ScreenNode) =
        generateSequence(node.parent) { it.parent }.any { it.visible && it.ownsContent }

    private fun element(
        node: ScreenNode, type: String, label: String, detail: String, checked: Boolean?,
    ) = ScreenElement(
        type, label, detail, node.id, node.clickable, node.enabled, node.selected, checked, node.bounds,
    )

    /**
     * The node to press for [label]. The text itself often can't be pressed, only the row or button
     * around it, so this returns the closest pressable node at or above the text. An exact match wins
     * over a prefix match, which wins over a match anywhere in the text.
     */
    fun findPressTarget(root: ScreenNode, label: String): ScreenNode? {
        val wanted = label.trim().lowercase()
        if (wanted.isEmpty()) return null
        var best: ScreenNode? = null
        var bestRank = Int.MAX_VALUE

        fun visit(node: ScreenNode) {
            if (node.visible) {
                val rank = listOfNotNull(node.text, node.description)
                    .minOfOrNull { rank(it.trim().lowercase(), wanted) } ?: NO_MATCH
                if (rank < NO_MATCH && rank < bestRank) {
                    val target = generateSequence(node) { it.parent }.firstOrNull { it.clickable }
                    if (target != null && target.enabled) {
                        best = target
                        bestRank = rank
                    }
                }
            }
            for (c in node.children) visit(c)
        }
        visit(root)
        return best
    }

    /** The node for a recorded press. Exact only: following a map must never press a lookalike. */
    fun findPress(root: ScreenNode, press: Press): ScreenNode? {
        for (node in walk(root)) {
            if (!node.visible) continue
            val matches = if (press.label != null) {
                node.text?.trim() == press.label || node.description?.trim() == press.label
            } else {
                node.id != null && node.id == press.id
            }
            if (!matches) continue
            val target = generateSequence(node) { it.parent }.firstOrNull { it.clickable }
            if (target != null && target.enabled) return target
        }
        return null
    }

    fun findScrollable(root: ScreenNode): ScreenNode? = walk(root).firstOrNull { it.visible && it.scrollable }

    private fun walk(node: ScreenNode): Sequence<ScreenNode> =
        sequenceOf(node) + node.children.asSequence().flatMap { walk(it) }

    private const val NO_MATCH = 3

    private fun rank(text: String, wanted: String) = when {
        text == wanted -> 0
        text.startsWith(wanted) -> 1
        text.contains(wanted) -> 2
        else -> NO_MATCH
    }
}
