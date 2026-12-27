plugins {
    id("nas.java-library")
}

dependencies {
    implementation(libs.jackson.databind)
    implementation(libs.jsch)
}
