pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/google") {
            name = "AliyunGoogle"
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        maven(providers.gradleProperty("jdcrRepo").getOrElse("../JdcrDependencies/sdk-repo")) {
            content { includeGroupAndSubgroups("com.github.ljwx") }
        }
        maven("https://maven.aliyun.com/repository/google") {
            name = "AliyunGoogle"
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        maven("https://jitpack.io") { content { includeGroupAndSubgroups("com.github.ljwx") } }
    }
}

rootProject.name = "JdcrFile"
include(":app")
include(":jdcrfile")
include(":file-core")
