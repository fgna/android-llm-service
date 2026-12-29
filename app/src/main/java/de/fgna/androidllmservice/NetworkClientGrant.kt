package de.fgna.androidllmservice

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/** Explicit owner grants, bound to the package and its current complete signer set. */
internal class NetworkClientGrant(private val context: Context) {
    private val prefs = context.getSharedPreferences("network-client-grant", Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    fun identity(packageName: String): String? = runCatching {
        val flags = PackageManager.GET_PERMISSIONS or if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = context.packageManager.getPackageInfo(packageName, flags)
        if (info.requestedPermissions?.contains(PERMISSION) != true) return null
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        signatures?.takeIf { it.isNotEmpty() }?.map { signer ->
            MessageDigest.getInstance("SHA-256").digest(signer.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
        }?.sorted()?.joinToString(":")
    }.getOrNull()

    private fun migrate() = synchronized(LOCK) {
        // Never rebind an old grant to a newly installed certificate, or another package.
        val old = prefs.getString("signer", null) ?: return@synchronized
        check(prefs.edit().apply {
            if (!prefs.contains(key(CLIENT))) putString(key(CLIENT), old)
            remove("signer")
        }.commit())
    }

    fun grant(packageName: String = CLIENT): Boolean {
        migrate()
        val signer = identity(packageName) ?: return false
        return prefs.edit().putString(key(packageName), signer).commit()
    }
    fun identitiesMatch(identities: Map<String, String>): Boolean = identities.all { (name, signer) -> identity(name) == signer }
    fun grantAll(identities: Map<String, String>): Boolean {
        migrate()
        if (!identitiesMatch(identities)) return false
        return prefs.edit().apply { identities.forEach { (name, signer) -> putString(key(name), signer) } }.commit()
    }
    fun revoke(packageName: String = CLIENT) {
        migrate()
        check(prefs.edit().remove(key(packageName)).commit())
    }
    fun isGranted(packageName: String = CLIENT): Boolean {
        migrate()
        return identity(packageName)?.let { it == prefs.getString(key(packageName), null) } == true
    }
    /** Clients advertise the optional discovery activity; stored grants remain visible for revocation. */
    @Suppress("DEPRECATION")
    fun clients(): List<String> {
        migrate()
        return (listOf(CLIENT) + prefs.all.keys.filter { it.startsWith("app:") }.map { it.removePrefix("app:") } +
            context.packageManager.queryIntentActivities(Intent(CLIENT_ACTION), 0).map { it.activityInfo.packageName })
            .distinct().filter { identity(it) != null || prefs.contains(key(it)) }.sorted()
    }
    fun allows(uid: Int): Boolean {
        if (uid == context.applicationInfo.uid) return true
        val packages = context.packageManager.getPackagesForUid(uid) ?: return false
        return packages.size == 1 && isGranted(packages.single())
    }
    private fun key(name: String) = "app:$name"
    companion object {
        const val CLIENT = "de.fgna.localchat"
        const val PERMISSION = "de.fgna.androidllmservice.permission.BIND_LLM_SERVICE"
        const val CLIENT_ACTION = "de.fgna.androidllmservice.CLIENT"
        private val LOCK = Any()
    }
}
