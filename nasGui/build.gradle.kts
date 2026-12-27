plugins {
    id("nas.java-library")
    id("nas.javafx")
}

dependencies {
    implementation(projects.iloCore)
    implementation(projects.scriptRunner)
}
