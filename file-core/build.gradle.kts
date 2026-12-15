plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.multiplatform.library)
    `maven-publish`
}

group = providers.gradleProperty("group").getOrElse("com.github.ljwx.JdcrFile")
version = providers.gradleProperty("version").getOrElse("1.0.0-SNAPSHOT")

kotlin {
    jvmToolchain(17)
    android {
        namespace = "com.jdcr.jdcrfile.core"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 24
    }
    jvm()
    iosArm64()
    iosSimulatorArm64()
    sourceSets {
        commonMain.dependencies {
            api(libs.coroutines.core)
            api("com.squareup.okio:okio:3.18.2")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}
