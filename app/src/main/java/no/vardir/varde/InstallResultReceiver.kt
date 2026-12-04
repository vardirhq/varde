package no.vardir.varde

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import no.vardir.varde.builds.ApkInstaller
import no.vardir.varde.builds.InstallOutcome

// Declared in the manifest by name, so it stays in the app's root package.
/** Receives PackageInstaller results: opens Android's confirmation when needed and records the outcome. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                else ApkInstaller.outcome = InstallOutcome.Failed("Android didn't show the install confirmation.")
            }
            PackageInstaller.STATUS_SUCCESS -> ApkInstaller.outcome = InstallOutcome.Installed
            else -> ApkInstaller.outcome = InstallOutcome.Failed(
                ApkInstaller.failureReason(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)))
        }
    }
}
