package com.draftpad.app.hid

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

class HidEventLog(private val capacity: Int = 50) {

    private val entries = ArrayDeque<String>(capacity)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun log(tag: String, message: String) {
        val ts = timeFormat.get()?.format(Date()) ?: "--:--:--"
        val line = "[$ts] $tag: $message"
        runCatching { android.util.Log.i("DraftPadHID", "$tag: $message") }
        synchronized(entries) {
            if (entries.size >= capacity) {
                entries.removeFirst()
            }
            entries.addLast(line)
        }
        for (l in listeners) {
            l.invoke()
        }
    }

    fun snapshot(): List<String> = synchronized(entries) { entries.toList() }

    fun snapshotText(): String = snapshot().asReversed().joinToString("\n")
}
