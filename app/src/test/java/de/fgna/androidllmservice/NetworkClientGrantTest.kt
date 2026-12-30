package de.fgna.androidllmservice

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class NetworkClientGrantTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val grants = NetworkClientGrant(context)
    private fun install(name: String, uid: Int, signer: String = "1234") {
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().apply { packageName = name; this.uid = uid }
            signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature(signer))) }
            requestedPermissions = arrayOf(NetworkClientGrant.PERMISSION)
        })
    }

    @Test fun independentIdentitiesRequireApprovalAndRevocationIsImmediate() {
        install("example.independent", 13001)
        install(NetworkClientGrant.CLIENT, 13002)
        assertFalse(grants.allows(13001))
        assertTrue(grants.grant("example.independent"))
        assertTrue(grants.allows(13001))
        assertFalse(grants.allows(13002))
        install("example.independent", 13001, "5678")
        assertFalse(grants.allows(13001))
        assertTrue(grants.grant("example.independent"))
        grants.revoke("example.independent")
        assertFalse(grants.allows(13001))
    }

    @Test fun legacyGrantOnlyMigratesToOriginalLocalChatSigner() {
        install(NetworkClientGrant.CLIENT, 13002)
        install("example.independent", 13001)
        val prefs = context.getSharedPreferences("network-client-grant", Context.MODE_PRIVATE)
        prefs.edit().putString("signer", grants.identity(NetworkClientGrant.CLIENT)).commit()
        assertTrue(grants.isGranted())
        assertFalse(grants.allows(13001))
        grants.revoke()
        assertFalse(NetworkClientGrant(context).isGranted())
        assertFalse(prefs.contains("signer"))
    }

    @Test fun signerReviewCannotGrantAChangedIdentityOrPartOfASelection() {
        install("example.one", 13003)
        install("example.two", 13004)
        val selected = mapOf("example.one" to grants.identity("example.one")!!, "example.two" to grants.identity("example.two")!!)
        install("example.two", 13004, "5678")
        assertFalse(grants.grantAll(selected))
        assertFalse(grants.isGranted("example.one"))
        assertFalse(grants.isGranted("example.two"))
    }

    @Test fun publicBinderDiscoveryRespectsIndependentSignerGrantAndRevocation() {
        install("example.independent", 13001)
        val service = org.robolectric.Robolectric.buildService(LlmBinderService::class.java).create().get()
        val binder = ILlmService.Stub.asInterface(service.onBind(null))
        org.robolectric.shadows.ShadowBinder.setCallingUid(13001)
        assertFalse(binder.providerProfilesJson.contains("\"type\":\"agent\""))
        assertTrue(grants.grant("example.independent"))
        assertTrue(binder.providerProfilesJson.contains("\"type\":\"agent\""))
        install("example.independent", 13001, "5678")
        assertFalse(binder.providerProfilesJson.contains("\"type\":\"agent\""))
        assertTrue(runCatching { binder.getAgentCapabilitiesForProfile("agent") }.exceptionOrNull() is SecurityException)
        assertTrue(grants.grant("example.independent"))
        grants.revoke("example.independent")
        assertFalse(binder.providerProfilesJson.contains("\"type\":\"agent\""))
    }

    @Test fun missingOrSharedUidClientIsDenied() {
        assertFalse(grants.grant("missing"))
        install("example.one", 13003)
        install("example.two", 13003)
        assertTrue(grants.grant("example.one"))
        assertFalse(grants.allows(13003))
    }
}
