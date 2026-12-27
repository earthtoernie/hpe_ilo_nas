plugins {
    id("nas.java-library")
}

dependencies {
    implementation(projects.iloCore)
    implementation(libs.jsch)
}

sourceSets {
    main {
        resources {
            // Single source of truth for bundled universal @NAS-SCRIPT-META scripts
            srcDir("../internal/scripts")
        }
    }
}
