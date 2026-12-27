pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "hpe-ilo-nas"
include("iloCore")
include("nasGui")
include("application")
