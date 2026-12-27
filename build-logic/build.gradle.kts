plugins {
    `kotlin-dsl`
}

tasks.named("compileKotlin") {
    outputs.cacheIf { false }
}
