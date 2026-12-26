import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.canape.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.canape.tv"
        minSdk = 25          // Fire OS 6 et plus (toutes les Fire TV encore à jour)
        targetSdk = 35
        versionCode = 11
        versionName = "0.11.0"
    }

    // Signature stable : la clé vit dans app/signing/ (dépôt privé, choix de Jeff).
    // Des variables d'environnement CANAPE_* peuvent la remplacer si besoin.
    val signingProps = Properties().apply {
        val f = file("signing/signing.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    fun env(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }
    val ksFile = env("CANAPE_KEYSTORE")?.let { file(it) } ?: file("signing/canape.jks")
    signingConfigs {
        if (ksFile.exists()) {
            create("release") {
                storeFile = ksFile
                storePassword = env("CANAPE_KEYSTORE_PASSWORD") ?: signingProps.getProperty("storePassword")
                keyAlias = env("CANAPE_KEY_ALIAS") ?: signingProps.getProperty("keyAlias")
                keyPassword = env("CANAPE_KEY_PASSWORD") ?: signingProps.getProperty("keyPassword")
            }
        }
    }

    // Trois versions de la même app :
    //  direct : APK installé avec Downloader, tout débloqué (version personnelle de Jeff)
    //  amazon : Amazon Appstore (Fire TV), achat Premium par Amazon
    //  play   : Google Play (Android TV), achat Premium par Google
    flavorDimensions += "store"
    productFlavors {
        create("direct") { dimension = "store" }
        create("amazon") { dimension = "store" }
        create("play") { dimension = "store" }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    testOptions {
        // Tests d'interface sur JVM (Robolectric) : ils pilotent l'app à la télécommande et prennent des captures.
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("roborazzi.test.record", "true")
            it.maxHeapSize = "3g"
        }
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")   // champs de saisie
    implementation("androidx.tv:tv-material:1.0.0")         // composants TV (focus D-pad)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("androidx.media3:media3-ui:$media3")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.moshi:moshi:1.15.2")   // lecture JSON au fil de l'eau (JsonReader seulement)
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")
    implementation("org.nanohttpd:nanohttpd:2.3.1")     // télécommande web (réseau local)
    "amazonImplementation"("com.amazon.device:amazon-appstore-sdk:3.0.9")   // achat intégré Amazon
    "playImplementation"("com.android.billingclient:billing-ktx:7.1.1")    // achat intégré Google Play

    testImplementation("junit:junit:4.13.2")
    testImplementation("net.sf.kxml:kxml2:2.3.0") // XmlPullParser hors Android
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.39.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
