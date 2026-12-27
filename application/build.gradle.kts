plugins {
    application
    id("nas.java-common")
    id("nas.javafx")
}

dependencies {
    implementation(projects.iloCore)
    implementation(projects.nasGui)

    runtimeOnly(libs.logback.classic)
}

application {
    mainModule.set("com.earthtoernie.nasapp")
    mainClass.set("com.earthtoernie.nas.app.MainNasGui")
    applicationDefaultJvmArgs = listOf(
        "--enable-native-access=com.earthtoernie.ilocore,javafx.graphics,ALL-UNNAMED"
    )
}
