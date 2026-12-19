plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("maven-publish")
}

android {
    namespace = "ai.umicat.sdk"
    compileSdk = 34

    defaultConfig {
        minSdk = 23
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    publishing {
        singleVariant("release") { withSourcesJar() }
    }
}

// JitPack builds a tag with `publishToMavenLocal` and serves what this publishes:
//   implementation("com.github.colorface-inc:umicat-android-sdk:v0.3.0")
afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                groupId = "com.github.colorface-inc"
                artifactId = "umicat-android-sdk"
                version = (findProperty("version") as String?)?.takeIf { it != "unspecified" } ?: "0.3.0"
            }
        }
    }
}

dependencies {
    implementation("com.google.android.play:integrity:1.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Optional: only games that opt in to PlayerIdentity.PlayGames need it, and
    // they add it themselves (see CLAUDE.md). Not shipped transitively.
    compileOnly("com.google.android.gms:play-services-games-v2:20.1.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    // android.jar's org.json is a stub that throws in JVM tests; use the real one.
    testImplementation("org.json:json:20240303")
}
