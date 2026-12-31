package com.example.teramera.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.teramera.core.network.LedgerApi
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Fallback direct-download URL when `/app/version` omits or blanks `apkUrl`. */
const val TERAMERA_APK_URL =
    "https://teramera-api.devbulchandani876.workers.dev/teramera.apk"

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
)

/**
 * Tells the user when a newer build is deployed and points them at its APK.
 *
 * The app deliberately does NOT download or install an APK itself: it opens
 * the Worker's `/teramera.apk` download in the browser, and Android's own
 * installer handles the update. This keeps `REQUEST_INSTALL_PACKAGES` out of
 * the manifest, and updates ship the moment a release is deployed instead of
 * waiting for an app-store review.
 */
@Singleton
class AppUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ledgerApi: LedgerApi,
) {

    /** Returns UpdateInfo when the server reports a newer build, else null. */
    suspend fun checkForUpdate(currentVersionCode: Int): UpdateInfo? = try {
        val v = ledgerApi.appVersion()
        if (v.versionCode > currentVersionCode) {
            UpdateInfo(
                versionCode = v.versionCode,
                versionName = v.versionName,
                apkUrl = v.apkUrl.ifBlank { TERAMERA_APK_URL },
            )
        } else null
    } catch (_: Exception) {
        null // offline / server down — never block the app over an update check
    }

    /** Opens the direct APK download in the browser; installing is the system's job. */
    fun openDownloadPage(apkUrl: String) {
        val target = apkUrl.ifBlank { TERAMERA_APK_URL }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                Toast.makeText(context, "Couldn't open the download page", Toast.LENGTH_LONG).show()
            }
    }
}
