package dev.cmpwebview

/**
 * Queues engine commands until a platform view is attached.
 */
internal class PendingEngineCommands {
    private val pending = mutableListOf<() -> Unit>()
    var attached: Boolean = false
        private set

    fun runOrQueue(block: () -> Unit) {
        if (attached) block() else pending += block
    }

    fun markAttached() {
        attached = true
        val copy = pending.toList()
        pending.clear()
        copy.forEach { it() }
    }

    fun markDetached() {
        attached = false
    }

    fun clear() {
        pending.clear()
        attached = false
    }
}
