plugins { id("com.android.application") }

val fixtureKey = layout.buildDirectory.file("agent-test-client.keystore")
val generateTestKey = tasks.register<Exec>("generateTestKey") {
    onlyIf { !fixtureKey.get().asFile.exists() }
    doFirst { fixtureKey.get().asFile.parentFile.mkdirs() }
    commandLine("${System.getProperty("java.home")}/bin/keytool", "-genkeypair", "-noprompt", "-keystore", fixtureKey.get().asFile,
        "-storepass", "android", "-keypass", "android", "-alias", "agent-client-fixture", "-keyalg", "RSA", "-validity", "3650",
        "-dname", "CN=Independent Agent Test Client")
}
android {
    namespace = "example.agentclient"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { applicationId = "example.agentclient"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "1" }
    signingConfigs {
        create("independentTest") { storeFile = fixtureKey.get().asFile; storePassword = "android"; keyAlias = "agent-client-fixture"; keyPassword = "android" }
    }
    buildTypes { getByName("debug") { signingConfig = signingConfigs.getByName("independentTest") } }
    buildFeatures { aidl = true }
    sourceSets.getByName("main").aidl.srcDir("../../app/src/main/aidl")
}
tasks.matching { it.name == "validateSigningDebug" }.configureEach { dependsOn(generateTestKey) }
