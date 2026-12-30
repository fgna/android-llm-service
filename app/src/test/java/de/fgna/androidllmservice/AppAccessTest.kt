package de.fgna.androidllmservice

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w400dp-h860dp-xxhdpi")
class AppAccessTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val grants = NetworkClientGrant(context)
    private val client = "example.personal.library"

    private fun install(name: String = client, signer: String = "1234", discover: Boolean = true, permission: Boolean = true) {
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().apply {
                packageName = name
                uid = 13001
                nonLocalizedLabel = "Personal Library"
                icon = android.R.drawable.ic_menu_agenda
            }
            requestedPermissions = if (permission) arrayOf(NetworkClientGrant.PERMISSION) else emptyArray()
            signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature(signer))) }
        })
        if (discover) shadowOf(context.packageManager).addResolveInfoForIntent(Intent(NetworkClientGrant.CLIENT_ACTION), ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = name; this.name = "ClientActivity" }
        })
    }

    private fun render() {
        compose.setContent {
            MaterialTheme {
                AppScreen(OnDeviceViewModel(context, FakeModels()), grants, NetworkServers(context))
            }
        }
        compose.onNodeWithText("App access").performClick()
    }
    private fun click(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    @Test fun discoveredAppUsesItsNameAndIconAndOnlyApprovesOnExplicitToggle() {
        install()
        val signer = grants.identity(client)!!
        render()
        compose.onNodeWithText("Personal Library").assertExists()
        compose.onNodeWithContentDescription("Icon for Personal Library", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Not approved").assertExists()
        compose.onNodeWithText(client).assertDoesNotExist()
        compose.onNodeWithText(signer).assertDoesNotExist()
        assertFalse(grants.allows(13001))
        click("Personal Library")
        compose.onNodeWithText("Allowed").assertExists()
        assertTrue(grants.allows(13001))
        click("Details for Personal Library")
        compose.onNodeWithText(client).assertExists()
        compose.onNodeWithText(signer).assertExists()
        click("Personal Library")
        compose.onNodeWithText("Not approved").assertExists()
        assertFalse(grants.allows(13001))
        compose.onNodeWithText("Local models").performClick()
        compose.onNodeWithText("App access").performClick()
        compose.onNodeWithText(signer).assertDoesNotExist()
        assertFalse(grants.isGranted(client))
    }

    @Test fun changedSignerRequiresApprovalAndAnUninstalledGrantCanBeRevoked() {
        install()
        assertTrue(grants.grant(client))
        install(signer = "5678")
        render()
        compose.onNodeWithText("Not approved").assertExists()
        assertFalse(grants.allows(13001))
        click("Personal Library")
        assertTrue(grants.allows(13001))
        shadowOf(context.packageManager).removePackage(client)
        compose.onNodeWithText("Local models").performClick()
        compose.onNodeWithText("App access").performClick()
        compose.onNodeWithText("Not installed").assertExists()
        click("Details for $client")
        click("Revoke approval")
        assertFalse(grants.clients().contains(client))
        install()
        assertFalse(grants.allows(13001))
    }

    @Test fun manualPackageApprovalStillRequiresAnInstalledCompatibleSigner() {
        install(discover = false)
        render()
        compose.onNodeWithText("Personal Library").assertDoesNotExist()
        click("Enter package name manually")
        val field = compose.onNode(hasSetTextAction() and hasText("Client package name"))
        field.performScrollTo().performTextReplacement(client)
        compose.onNodeWithText("Personal Library").assertExists()
        compose.onNodeWithText(grants.identity(client)!!).assertDoesNotExist()
        click("Approve this app")
        assertTrue(grants.isGranted(client))
        click("Personal Library")
        assertFalse(grants.isGranted(client))
        field.performScrollTo().performTextReplacement("example.incompatible")
        install(name = "example.incompatible", discover = false, permission = false)
        click("Approve this app")
        compose.onNodeWithText("App is missing, not visible, or does not request the Binder permission.").performScrollTo().assertIsDisplayed()
        assertFalse(grants.isGranted("example.incompatible"))
    }
}
