package de.fgna.androidllmservice

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/** One explicit owner grant for the installed LocalChat signing identity. */
internal class NetworkClientGrant(private val context: Context) {
    private val prefs = context.getSharedPreferences("network-client-grant", Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    private fun identity(): String? = runCatching {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val info = pm.getPackageInfo(CLIENT, flags)
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
            else info.signatures
        val signer = signatures?.singleOrNull() ?: return null
        MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }.getOrNull()

    fun grant(): Boolean {
        val signer = identity() ?: return false
        return prefs.edit().putString("signer", signer).commit()
    }

    fun revoke() { prefs.edit().remove("signer").commit() }

    fun isGranted(): Boolean {
        val signer = identity() ?: return false
        return signer == prefs.getString("signer", null)
    }

    fun allows(uid: Int): Boolean {
        if (uid == context.applicationInfo.uid) return true
        val packages = context.packageManager.getPackagesForUid(uid) ?: return false
        return packages.size == 1 && packages[0] == CLIENT && isGranted()
    }

    companion object { const val CLIENT = "de.fgna.localchat" }
}
