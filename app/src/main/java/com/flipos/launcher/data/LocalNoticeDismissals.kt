package com.flipos.launcher.data

/** A process-local suppression of ongoing notices in this launcher only.
 * No notification text or state is written to disk. Removing an active key,
 * changing its displayed content, or becoming system-clearable re-shows it. */
internal class LocalNoticeDismissals {
    data class Entry(val key: String, val signature: String, val clearable: Boolean)
    private val hidden = HashMap<String, String>()

    fun isEmpty() = hidden.isEmpty()

    fun hide(entry: Entry): Boolean {
        if (entry.clearable) return false
        return hidden.put(entry.key, entry.signature) != entry.signature
    }

    fun visible(entries: List<Entry>): List<Entry> {
        val active = entries.associateBy { it.key }
        hidden.entries.removeAll { (key, signature) ->
            val entry = active[key]
            entry == null || entry.clearable || entry.signature != signature
        }
        return entries.filter { hidden[it.key] != it.signature }
    }
}
