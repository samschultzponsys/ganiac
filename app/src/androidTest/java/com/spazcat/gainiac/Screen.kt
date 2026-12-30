package com.spazcat.gainiac

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** Uses the app the way a person would: by finding text on screen and pressing it. */
object Screen {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val app get() = instrumentation.targetContext.applicationContext as GainiacApp
    val out by lazy { File(app.getExternalFilesDir(null), "results").apply { mkdirs() } }

    fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    fun shot(name: String) {
        SystemClock.sleep(800)
        instrumentation.uiAutomation.takeScreenshot()?.let { shot ->
            File(out, "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun nodes(): List<AccessibilityNodeInfo> {
        val found = mutableListOf<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isVisibleToUser) found += node
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(instrumentation.uiAutomation.rootInActiveWindow)
        return found
    }

    fun texts() = nodes().mapNotNull { it.text?.toString()?.takeIf(String::isNotBlank) }

    fun has(text: String) = texts().any { it.equals(text, ignoreCase = true) }

    fun waitFor(what: String, seconds: Int = 20, check: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (!check()) {
            if (SystemClock.elapsedRealtime() > end) throw AssertionError("timed out waiting for $what\nscreen: ${texts()}\n${AppLog.text()}")
            SystemClock.sleep(150)
        }
    }

    fun see(text: String, seconds: Int = 20) = waitFor("\"$text\" on screen", seconds) { has(text) }

    /** Matches the text, or the description of something without text. */
    private fun named(text: String) = nodes().lastOrNull {
        // Android 10 adds the state to the text of a switch.
        it.text?.toString()?.removeSuffix(" ON")?.removeSuffix(" OFF").equals(text, ignoreCase = true) || it.contentDescription?.toString().equals(text, ignoreCase = true)
    }

    fun press(text: String) {
        waitFor("\"$text\" to press") { scrollTo(text) }
        val node = named(text)!!
        val target = generateSequence(node) { it.parent }.first { it.isClickable }
        check(target.isEnabled && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "cannot press $text" }
        SystemClock.sleep(400)
    }

    private fun scrollTo(text: String): Boolean {
        repeat(8) {
            if (named(text) != null) return true
            val list = nodes().firstOrNull { it.isScrollable } ?: return false
            if (!list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return false
            SystemClock.sleep(400)
        }
        return false
    }

    fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
