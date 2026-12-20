import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes from android/keystore.properties (git-ignored), never from this file.
// storeFile=/path/to/release.jks  keyAlias=...  and optionally storePassword=...  keyPassword=...
// Leave the passwords out of the file to read them from DALBIT_STORE_PASSWORD / DALBIT_KEY_PASSWORD
// at build time instead (DALBIT_KEY_PASSWORD defaults to the store password, as in PKCS12 keystores).
val signing = Properties().apply {
    val f = rootProject.file("keystore.properties")
    // Read as UTF-8: the plain InputStream overload decodes ISO-8859-1 and garbles non-ASCII paths.
    if (f.exists()) f.reader(Charsets.UTF_8).use { load(it) }
}

android {
    namespace = "kr.ericssam.dalbit"
    compileSdk = 36

    defaultConfig {
        applicationId = "kr.ericssam.dalbit"
        minSdk = 30
        targetSdk = 35
        versionCode = 3
        versionName = "2.0.1"
    }

    signingConfigs {
        if (signing.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                val storePw = signing.getProperty("storePassword")?.ifBlank { null } ?: System.getenv("DALBIT_STORE_PASSWORD")
                storePassword = storePw
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")?.ifBlank { null }
                    ?: System.getenv("DALBIT_KEY_PASSWORD")?.ifBlank { null } ?: storePw
            }
        }
    }

    buildTypes {
        release {
            // R8 shrinks the Claude SDK to what Dalbit actually uses; the SDK ships its own keep rules.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

android.packaging {
    resources {
        excludes += setOf(
            "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module",
            "META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties",
        )
    }
}

dependencies {
    // Official Claude SDK (Java/Kotlin). The phone calls the Claude API directly with the user's own key.
    implementation("com.anthropic:anthropic-java:3.25.0")
    // Jackson's Kotlin module reflects with kotlin-reflect; keep it on the same version as the Kotlin compiler.
    implementation("org.jetbrains.kotlin:kotlin-reflect:2.2.10")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
