"""Issue #50: settings are organized into On-device, Remote and Agents tabs.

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
        self.assertEqual(["on-device", "remote", "agents"], constants)

    def test_main_activity_renders_three_top_level_tabs(self):
        source = read("MainActivity.kt")
        self.assertIn("TabRow(", source)
        self.assertIn("SettingsTabs.all.forEach", source)
        self.assertIn("SettingsTabs.byId(selectedTabId)", source)

    def test_tab_selection_survives_recreation(self):
        source = read("MainActivity.kt")
        self.assertIn("rememberSaveable", source)
        self.assertIn("SettingsTab.ON_DEVICE.id", source)

    def test_remote_tab_uses_direct_lan_provider_settings(self):
        source = read("MainActivity.kt")
        self.assertIn("LanSettings(lanProvider, ::tr)", source)

    def test_agents_tab_uses_agent_provider_settings_and_capabilities(self):
        source = read("MainActivity.kt")
        self.assertIn("LanSettings(agentProvider, ::tr)", source)
        self.assertIn("AgentCapabilities(agentProvider, ::tr)", source)

    def test_network_access_control_is_preserved_for_both_network_tabs(self):
        source = read("MainActivity.kt")
        self.assertGreaterEqual(source.count("NetworkAccessCard(networkGranted"), 2)
        self.assertIn("networkGrant.revoke()", source)
        self.assertIn("networkGrant.grant()", source)

    def test_on_device_tab_keeps_model_and_runtime_management(self):
        source = read("MainActivity.kt")
        for fragment in ("onRegisterModel", "onClearModel", "onDiagnose", "picker.launch"):
            self.assertIn(fragment, source)

    def test_remote_and_agents_settings_keep_endpoint_model_auth_tls_and_test(self):
        source = read("LanSettings.kt")
        for fragment in (
            "HTTPS URL",
            "Bearer token",
            "SHA-256 certificate fingerprint",
            "Verbindung testen",
        ):
            self.assertIn(fragment, source)

    def test_capability_activation_stays_in_localchat(self):
        source = read("LanSettings.kt")
        self.assertIn(
            "Die Aktivierung von Fähigkeiten pro Konversation erfolgt in LocalChat.",
            source,
        )
        self.assertIn(
            "Capability activation per conversation happens in LocalChat.",
            source,
        )

    def test_saved_settings_and_credentials_are_not_migrated(self):
        source = read("LanInferenceProvider.kt")
        for fragment in (
            '"lan-provider"',
            '"agent-provider"',
            '"base-url"',
            '"model"',
            '"encrypted-token"',
            '"certificate-sha256"',
        ):
            self.assertIn(fragment, source)


if __name__ == "__main__":
    unittest.main()