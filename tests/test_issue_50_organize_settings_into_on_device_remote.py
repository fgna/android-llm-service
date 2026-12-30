"""Settings navigation regressions, updated for issue #75.

This repository is a Kotlin/Android project, so the behavioural unit tests
live under app/src/test and run via ./gradlew test. The checks below are
source-level acceptance gates for the UI-only tab reorganization and run
under any Python test runner (pytest or unittest).
"""

import re
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
JAVA_ROOT = REPO_ROOT / "app" / "src" / "main" / "java" / "de" / "fgna" / "androidllmservice"


def read(relative_path: str) -> str:
    return (JAVA_ROOT / relative_path).read_text(encoding="utf-8")


class Issue50SettingsTabsTest(unittest.TestCase):
    def test_settings_tabs_define_the_three_required_tabs_in_order(self):
        source = read("SettingsTabs.kt")
        constants = re.findall(r'^\s+[A-Z][A-Z_]*\("([a-z-]+)"\),$', source, flags=re.MULTILINE)
        self.assertEqual(["on-device", "remote", "app-access"], constants)

    def test_app_screen_renders_three_top_level_tabs(self):
        source = read("AppScreen.kt")
        self.assertIn("TabRow(", source)
        self.assertIn("SettingsTabs.all.forEach", source)
        self.assertIn("SettingsTabs.byId(selectedTabId)", source)

    def test_tab_selection_survives_recreation(self):
        source = read("AppScreen.kt")
        self.assertIn("rememberSaveable", source)
        self.assertIn("SettingsTab.ON_DEVICE.id", source)

    def test_remote_tab_uses_direct_lan_provider_settings(self):
        self.assertIn("ServersCard(network, ::tr)", read("AppScreen.kt"))
        self.assertIn("LanSettings(state.endpoint(server), state.draft(server), tr", read("NetworkTabs.kt"))

    def test_agents_tab_uses_agent_provider_settings_and_capabilities(self):
        source = read("AppScreen.kt")
        self.assertIn("AgentsCard(network,", source)
        self.assertIn("capabilityText(agentState.discovery.value, tr)", read("AgentsCard.kt"))

    def test_network_form_drafts_are_retained_across_tab_navigation(self):
        self.assertIn("remember(servers) { NetworkSettingsState(servers) }", read("AppScreen.kt"))
        self.assertIn("LanProviderState.forProvider(endpoint(server))", read("NetworkTabs.kt"))
        lan_settings = read("LanSettings.kt")
        for fragment in ("var url by state.url", "var model by state.model", "var fingerprint by state.fingerprint", "var token by state.token"):
            self.assertIn(fragment, lan_settings)
        self.assertNotIn("rememberSaveable", lan_settings)

    def test_agent_capabilities_use_discovery_state_not_hardcoded_flags(self):
        state_source = read("LanProviderState.kt")
        for fragment in ("NotConfigured", "Untested", "Discovered", "Failed"):
            self.assertIn(fragment, state_source)
        session = read("LanEndpointSession.kt")
        self.assertIn("capabilityDiscoveredByConnectionTest(result.modelName)", session)
        self.assertIn("CapabilityDiscovery.Failed(lanDiagnostic(failure))", session)
        self.assertIn("state.discovery.value", session)
        self.assertNotIn("supportedCapabilityNames", session + read("AgentsCard.kt"))
        self.assertIn("when (discovery)", session)

    def test_connection_and_save_behavior_is_delegated_to_the_endpoint_session(self):
        lan_settings = read("LanSettings.kt")
        self.assertIn("remember(provider.id) { LanEndpointSession(provider, state, tr) }", lan_settings)
        self.assertIn("saveAndTest(session::save)", lan_settings)
        self.assertIn("scope.launch { session.runConnectionTest() }", lan_settings)

    def test_settings_ui_consumes_the_endpoint_provider_seam(self):
        self.assertIn("provider: LanEndpointProvider", read("LanSettings.kt"))
        self.assertIn("fun forProvider(provider: LanEndpointProvider)", read("LanProviderState.kt"))
        self.assertIn(": InferenceProvider, LanEndpointProvider", read("LanInferenceProvider.kt"))
        main = read("AppScreen.kt")
        self.assertIn("servers: ServerCatalog", main)
        self.assertIn("fun endpoint(serverId: String): LanEndpointProvider", read("NetworkServers.kt"))

    def test_capability_display_mapping_drives_the_agents_tab(self):
        self.assertIn("fun capabilityText(discovery: CapabilityDiscovery, tr: Tr)", read("LanEndpointSession.kt"))
        self.assertIn("capabilityText(agentState.discovery.value, tr)?.let", read("AgentsCard.kt"))

    def test_behavioral_regression_tests_drive_production_session_and_state(self):
        tests = (
            REPO_ROOT
            / "app"
            / "src"
            / "test"
            / "java"
            / "de"
            / "fgna"
            / "androidllmservice"
            / "SettingsTabsTest.kt"
        ).read_text(encoding="utf-8")
        for fragment in (
            "fun draftsSurviveTabNavigationAndStaySeparatePerProvider()",
            "fun recreatedScreenReloadsSavedValuesAndNeverRestoresTokenDrafts()",
            "fun successfulConnectionTestPublishesDiscoveredCapabilities()",
            "fun savingEndpointSettingsInvalidatesPreviouslyDiscoveredCapabilities()",
            "fun failedSaveKeepsDraftsAndDiscoveryUntouched()",
            "LanProviderState.forProvider(",
            "LanEndpointSession(",
            "runConnectionTest()",
            "session.save()",
            "capabilityText(",
        ):
            self.assertIn(fragment, tests)

    def test_network_access_control_is_centralized_for_all_network_offerings(self):
        source = read("AppScreen.kt")
        # One authorization destination covers every network offering.
        self.assertIn("SettingsTab.APP_ACCESS -> NetworkAccessCard(networkGrant, ::tr)", source)
        self.assertEqual(1, source.count("NetworkAccessCard(networkGrant,"))
        access = read("AppAccess.kt")
        self.assertIn("grants.revoke(client)", access)
        self.assertIn("grants.grant(client)", access)
        self.assertNotIn("grants.grantAll", read("AgentSetupWizard.kt"))

    def test_on_device_tab_keeps_model_and_runtime_management(self):
        self.assertIn("SettingsTab.ON_DEVICE -> OnDeviceTab(onDevice, ::tr)", read("AppScreen.kt"))
        source = read("OnDeviceTab.kt") + read("ModelCard.kt")
        for fragment in ("state::startImport", "state.remove(", "state.diagnose(", "state.generate(", "picker.launch"):
            self.assertIn(fragment, source)

    def test_remote_and_agents_settings_keep_endpoint_model_auth_tls_and_test(self):
        source = read("LanSettings.kt")
        for fragment in (
            "Address",
            "Token (saved)",
            "Certificate fingerprint (SHA-256)",
            "Verbindung testen",
        ):
            self.assertIn(fragment, source)

    def test_capability_activation_stays_in_client_app(self):
        source = read("GuideScreen.kt")
        self.assertIn(
            "Aktiviere die Fähigkeiten pro Unterhaltung in der Client-App.",
            source,
        )
        self.assertIn(
            "Enable capabilities per conversation in the client app.",
            source,
        )

    def test_help_describes_standalone_local_inference_and_current_remote_limit(self):
        source = read("GuideScreen.kt")
        for text in (
            "Teste das Modell direkt hier",
            "Test the model here under Try it",
            "LocalChat ist optional",
            "LocalChat is optional",
            "Netzwerkzugriff braucht eine ausdrückliche Freigabe für jede installierte Client-App und ihre aktuelle Signatur.",
            "Network access requires explicit approval for each installed client app and its current signing identity.",
            "Andere kompatible Apps können lokale Modelle unabhängig davon nutzen.",
            "Other compatible apps can use local models independently.",
            "Personal Library oder LocalChat",
            "Personal Library or LocalChat",
            "App-Zugriff",
            "App access",
            "Client-Paketname",
            "Client package name",
            "Servers and agents receive messages only for explicitly selected, authorized network requests.",
        ):
            self.assertIn(text, source)
        self.assertNotIn("Öffne LocalChat und schreibe los.", source)
        self.assertNotIn("Open LocalChat and start writing.", source)
        self.assertNotIn("auf explizit freigegebenes LocalChat beschränkt", source)
        self.assertNotIn("restricted to authorized LocalChat", source)
        self.assertNotIn("restricted to explicitly authorized LocalChat", source)
        self.assertNotIn("Derzeit kann nur LocalChat diese Freigabe erhalten.", source)
        self.assertNotIn("Currently only LocalChat can receive this grant.", source)
        readme = (REPO_ROOT / "README.md").read_text(encoding="utf-8")
        for text in (
            "no chat app is required",
            "TaskOS     Personal Library     LocalChat     Other compatible apps",
            "another model copy",
            "on-device inference for compatible clients independently of LocalChat",
            "The optional local HTTP API has its own token.",
            "Network inference requires an explicit owner grant to each installed client package and its current signing identity.",
        ):
            self.assertIn(text, readme)
        self.assertNotIn("other clients cannot use these network profiles yet", readme)

    def test_saved_settings_and_credentials_are_not_migrated(self):
        source = read("LanInferenceProvider.kt") + read("NetworkServers.kt")
        for fragment in (
            '"lan-provider"',
            '"agent-provider"',
            '"base-url"',
            '"model"',
            '"encrypted-token"',
            '"certificate-sha256"',
        ):
            self.assertIn(fragment, source)

    def test_documentation_matches_verified_discovery_behavior(self):
        readme = (REPO_ROOT / "README.md").read_text(encoding="utf-8")
        changelog = (REPO_ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
        self.assertIn("discovered by the connection test", readme)
        self.assertIn("discovered by the connection test", changelog)


if __name__ == "__main__":
    unittest.main()
