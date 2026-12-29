package com.spazcat.gainiac

import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.spazcat.gainiac.update.ApkInstaller
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Installs a newer build over this one, the way the updater does. Success kills this process, so
 * scripts/emulator-test.sh runs it separately and judges it by the installed version afterwards.
 */
@RunWith(AndroidJUnit4::class)
class SelfUpdateTest {
    @Test
    fun installNewerBuild() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as GainiacApp
        app.startActivity(Intent(app, ChangelogActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(2000)
        // Same folder the updater downloads to.
        val apk = File(app.cacheDir, "update/newer.apk").apply { parentFile!!.mkdirs() }
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("cat /data/local/tmp/newer.apk"))
            .use { input -> apk.outputStream().use { input.copyTo(it) } }
        ApkInstaller.install(app, apk)
        Thread.sleep(20_000)
    }
}
