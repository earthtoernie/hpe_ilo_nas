plugins {
    id("myproject.java-library-conventions")
}

val currentOS = org.gradle.nativeplatform.platform.internal.DefaultNativePlatform.getCurrentOperatingSystem()
val osArch = System.getProperty("os.arch")

val platform = when {
    currentOS.isWindows -> "win"
    currentOS.isMacOsX -> if (osArch == "aarch64") "mac-aarch64" else "mac"
    currentOS.isLinux -> if (osArch == "aarch64") "linux-aarch64" else "linux"
    else -> "linux"
}

dependencies {
    implementation(project(":iloCore"))
    implementation("org.openjfx:javafx-base:25.0.5.1:$platform")
    implementation("org.openjfx:javafx-controls:25.0.5.1:$platform")
    implementation("org.openjfx:javafx-graphics:25.0.5.1:$platform")
    implementation("org.openjfx:javafx-fxml:25.0.5.1:$platform")
}
