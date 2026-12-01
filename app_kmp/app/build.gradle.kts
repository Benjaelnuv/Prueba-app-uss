import java.util.Properties
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
}

// ---- Firma de release: NUNCA en git. Se lee de variables de entorno o de keystore.properties (ignorado).
// Variables: TIENDA_KEYSTORE_FILE, TIENDA_KEYSTORE_PASSWORD, TIENDA_KEY_ALIAS, TIENDA_KEY_PASSWORD
val propsFirma = Properties().apply {
    val archivo = rootProject.file("keystore.properties")
    if (archivo.exists()) archivo.inputStream().use { load(it) }
}
fun firma(clave: String, variable: String): String? =
    System.getenv(variable)?.takeIf { it.isNotBlank() } ?: propsFirma.getProperty(clave)?.takeIf { it.isNotBlank() }

val archivoFirma = firma("storeFile", "TIENDA_KEYSTORE_FILE")

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":shared"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.cio)
            implementation(libs.sqldelight.android.driver)
            implementation("androidx.activity:activity-compose:1.9.2")
        }
        val desktopMain by getting
        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.ktor.client.cio)
            implementation(libs.sqldelight.sqlite.driver)
        }
    }
}

android {
    namespace = "com.tienda.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.tienda.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 3
        versionName = "1.0.0-beta.1"
    }
    signingConfigs {
        if (archivoFirma != null) {
            create("release") {
                storeFile = rootProject.file(archivoFirma)
                storePassword = firma("storePassword", "TIENDA_KEYSTORE_PASSWORD")
                keyAlias = firma("keyAlias", "TIENDA_KEY_ALIAS")
                keyPassword = firma("keyPassword", "TIENDA_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // Sin keystore configurado, el release sale sin firmar (no falla el build).
            if (archivoFirma != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

compose.desktop {
    application {
        mainClass = "com.tienda.app.MainKt"
        nativeDistributions {
            // Instalador de Windows (MSI). Se genera en Windows: jpackage necesita WiX Toolset.
            targetFormats(TargetFormat.Msi)
            packageName = "MiTienda"
            packageVersion = "1.0.0"           // MSI exige mayor > 0 (sin sufijo beta)
            description = "Mi Tienda · ventas y control para locales rurales"
            vendor = "Benjamín Bustos"
            windows {
                menu = true
                menuGroup = "Mi Tienda"
                shortcut = true
                dirChooser = true
                // Identificador fijo: permite actualizar el MSI sin duplicar la instalación
                upgradeUuid = "8f0c2c1e-5d3a-4b7e-9a61-2f4d8e9c1a70"
            }
        }
    }
}
