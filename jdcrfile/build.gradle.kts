plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

android {
    publishing { singleVariant("release") }
    namespace = "com.jdcr.jdcrfile.sdk"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        minSdk = 24

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    api(project(":file-core"))
    api("com.github.ljwx.jdcrlog:jdcrlog-android:1.3.5-SNAPSHOT")
    api("com.github.ljwx:JdcrPermissions:1.0.1")
    testImplementation(libs.junit)
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                groupId = providers.gradleProperty("group").getOrElse("com.github.jdcr")
                artifactId = "JdcrFile"
                version = providers.gradleProperty("version").getOrElse("0.3.0-SNAPSHOT")
            }
        }
    }
}
