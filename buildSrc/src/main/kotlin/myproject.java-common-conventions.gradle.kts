plugins {
    java
}

version = "1.0.0"
group = "com.earthtoernie"

repositories {
    mavenCentral()
}

java {
    modularity.inferModulePath.set(true)
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

dependencies {
    implementation("org.slf4j:slf4j-api:2.0.17")

    testImplementation("org.junit.jupiter:junit-jupiter-api:6.1.3")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:6.1.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.1.3")
    testImplementation("ch.qos.logback:logback-classic:1.6.10")
}

val sharedLogback = project.rootProject.layout.projectDirectory.file("buildSrc/src/main/resources/logback-test.xml")

tasks.matching { it.name == "processTestResources" }.configureEach {
    (this as? Copy)?.from(sharedLogback)
}
