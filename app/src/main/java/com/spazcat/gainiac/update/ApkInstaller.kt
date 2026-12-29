package com.spazcat.gainiac.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import com.spazcat.gainiac.GainiacApp
import java.io.File
import java.io.IOException

/** Hands a downloaded APK to Android. Android 12 and later can update without a prompt; older versions ask once. */
object ApkInstaller {
    fun install(context: Context, apk: File) {
        check(context, apk)
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // Mutable because Android adds the result to it. The target is our own private receiver.
                val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val result = PendingIntent.getBroadcast(
                    context, id, Intent(context, InstallResultReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable,
                )
                session.commit(result.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** Android enforces all of this too, but with far less helpful messages. */
    private fun check(context: Context, apk: File) {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: throw IOException("the download is not a valid APK")
        if (info.packageName != context.packageName) throw IOException("the download is a different app (${info.packageName})")
        val current = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val theirs = info.signingInfo?.apkContentsSigners?.toSet()
        val ours = current.signingInfo?.apkContentsSigners?.toSet()
        // Some Android versions cannot read an APK file's signature here. Android still checks it on install.
        if (!theirs.isNullOrEmpty() && theirs != ours) {
            throw IOException("the new version is signed with a different key. Uninstall Gainiac once, install the new APK, and grant DUMP again.")
        }
        if (info.longVersionCode <= current.longVersionCode) throw IOException("the download is not newer than this build")
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as GainiacApp).updater
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                try {
                    context.startActivity(confirm!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: RuntimeException) {
                    updater.installFailed("Android could not show its install screen: $e")
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> updater.installFailed("Install was cancelled.")
            else -> updater.installFailed("Android refused the update (code $status): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }
}
