package com.example.teramera.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.teramera.core.network.LedgerApi
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** teramera's public PhonePe Appstore listing. */
const val PHONEPE_STORE_URL =
    "https://www.phonepeappstore.com/apps/finance/teramera/com.example.teramera/?page=details&id=com.example.teramera"

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val storeUrl: String,
)

/**
 * Tells the user when a newer build exists and sends them to the store — the
 * only distribution channel.
 *
 * teramera no longer downloads or installs APKs itself. The Worker's
 * `/app/version` only answers "is there a newer version, and where is the
 * listing"; the PhonePe Appstore owns the download and the update. That keeps
 * `REQUEST_INSTALL_PACKAGES` out of the manifest (a store-review requirement,
 * Dec 2026) and avoids out-of-store update prompts.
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
                storeUrl = v.storeUrl?.takeIf { it.isNotBlank() } ?: PHONEPE_STORE_URL,
            )
        } else null
    } catch (_: Exception) {
        null // offline / server down — never block the app over an update check
    }

    /** Opens the PhonePe Appstore listing; the store handles download and install. */
    fun openStoreListing(url: String) {
        val target = url.ifBlank { PHONEPE_STORE_URL }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                Toast.makeText(context, "Couldn't open the PhonePe Appstore", Toast.LENGTH_LONG).show()
            }
    }
}
