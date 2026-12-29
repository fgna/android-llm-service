pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Android LLM Service"
include(":app")

// Owner-operated independent Binder smoke client; excluded from normal app builds.
if (providers.gradleProperty("agentTestClient").isPresent) {
    include(":agent-test-client")
    project(":agent-test-client").projectDir = file("tools/agent_test_client")
}
