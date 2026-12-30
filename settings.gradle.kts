pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ivicar-360-viewer"
include(":shared", ":desktopApp")
include(":renderer-bgfx-jvm")
