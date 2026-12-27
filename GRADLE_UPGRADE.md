# Gradle 9 Build Upgrade: `buildSrc` → `build-logic` + Version Catalog

This repository preserves both Gradle layouts in Git history so you can compare them directly:

```bash
git diff ff5a4a2..HEAD
```

- **Commit `ff5a4a2`**: Initial JavaFX NAS Manager using the classic `buildSrc/` convention-plugin layout (matching `archive/usb_exemplary/`).
- **This commit (`HEAD`)**: Modern Gradle 9 layout using an included build (`build-logic/`), a Version Catalog (`gradle/libs.versions.toml`), centralized repositories, type-safe project accessors, and Configuration Cache.

---

## Background: Why Gradle Changed Its Recommended Approach

If you learned Gradle a few years ago, `allprojects {}` / `subprojects {}` and then `buildSrc/` were the official patterns in Gradle's own docs. Gradle moved away from them because of how **large multi-module builds scale** and because of Gradle's multi-year push toward **Configuration Cache** and **Isolated Projects**.

### Era 1 (Gradle 2–5): Root `allprojects {}` and `subprojects {}`
Early Gradle projects centralized shared config in a root `build.gradle`:
```kotlin
subprojects {
    apply(plugin = "java")
    repositories { mavenCentral() }
}
```
It looked concise, but it created **cross-project mutation**: one build script silently reached into and mutated other projects during configuration. That meant:
- You could not understand a subproject just by reading its own `build.gradle.kts`.
- Gradle had to configure projects sequentially and could not safely cache or parallelize configuration per module.

### Era 2 (Gradle 5–6): Convention plugins in `buildSrc/`
To eliminate `subprojects {}`, Gradle promoted **convention plugins** inside a magic `buildSrc/` directory. Each module explicitly opted into shared conventions with `plugins { id("myproject.java-library-conventions") }`.

That was a big improvement in readability, **but `buildSrc/` had deep architectural baggage**:
1. **Global classpath injection**: `buildSrc` is a hardcoded special-case inside Gradle that puts its compiled output onto the buildscript classpath of *every* project in the build — even modules that don't use it.
2. **Whole-build cache invalidation**: Because `buildSrc` sits on every project's classpath, editing a single line, comment, or library version in `buildSrc` invalidates task up-to-date checks and build cache entries across **the entire repository**.
3. **The `Versions.kt` anti-pattern**: Many teams put a `Versions.kt` object inside `buildSrc` to centralize dependency versions. Bumping one test library version forced Gradle to recompile `buildSrc` and invalidated tasks for *every* module in the repo.
4. **Poor composability**: `buildSrc` couldn't easily be reused across multiple repositories, couldn't be skipped when unneeded, and didn't behave like a normal Gradle build.

### Era 3 (Gradle 7–9): Included Builds (`build-logic/`), Version Catalogs, and Project Isolation
Rather than piling more special cases onto `buildSrc`, the Gradle team replaced each of its jobs with first-class, composable primitives designed for **fast, incremental, isolated builds**:

- **Composite / Included Builds (`pluginManagement { includeBuild("build-logic") }`, Gradle 7.0+)** replaced `buildSrc/` for convention plugins. `build-logic/` is just an ordinary Gradle build that provides plugins: only modules that actually apply a changed plugin are affected, and you can later publish `build-logic/` to an internal Maven repo without changing any subproject's `plugins {}` block.
- **Version Catalogs (`gradle/libs.versions.toml`, stable in Gradle 7.4+)** replaced `buildSrc` `Versions.kt` files. Changing one library version in `libs.versions.toml` only re-runs tasks in the modules that actually declare that dependency.
- **Settings-level Repositories (`dependencyResolutionManagement`, Gradle 6.8+)** replaced `allprojects { repositories { ... } }` so repositories stay declared in one place without cross-project mutation.
- **Configuration Cache (stable in Gradle 8+) & Isolated Projects (rolling out in Gradle 8–9)** are the ultimate reason for all of the above: when every module is self-contained and declares its plugins and dependencies declaratively, Gradle can cache the entire task graph (dropping repeat builds to a fraction of a second) and configure subprojects independently in parallel.

---

## Summary of Changes

| Area | Before (`buildSrc`) | After (Modern Gradle 9) | Why It’s Better |
| --- | --- | --- | --- |
| **Convention plugins** | `buildSrc/` | `build-logic/` via `pluginManagement { includeBuild("build-logic") }` | Editing `buildSrc` invalidates the build cache for **every** subproject and injects its classpath everywhere. An included build (`build-logic`) is properly isolated, caches cleanly, and scales cleanly. |
| **Dependency versions** | Hardcoded strings duplicated across `buildSrc` and module `build.gradle.kts` files | Single `gradle/libs.versions.toml` Version Catalog | One place to bump Java, JavaFX, Jackson, JSch, SLF4J, Logback, or JUnit versions, with IDE autocomplete and compile-time checked `libs.*` accessors. |
| **JavaFX platform setup** | OS/arch detection + 4× `org.openjfx:javafx-*` copy-pasted in both `nasGui` and `application`, using internal `DefaultNativePlatform` API | Reusable `id("nas.javafx")` convention plugin using standard `os.name` / `os.arch` properties | Zero duplication across UI/app modules and no reliance on private Gradle internal APIs that can break across Gradle releases. |
| **Repositories** | Declared inside convention plugins / subprojects | Centralized once in `settings.gradle.kts` (`dependencyResolutionManagement` with `FAIL_ON_PROJECT_REPOS`) | Prevents accidental inconsistent or hidden repository definitions across modules. |
| **Inter-module deps** | String-based `implementation(project(":iloCore"))` | Type-safe `implementation(projects.iloCore)` (`TYPESAFE_PROJECT_ACCESSORS`) | Refactor-safe with full IDE navigation and compile-time checking. |
| **Test logging resource** | `buildSrc` cross-project copy hook into every subproject's `processTestResources` | Standard `iloCore/src/test/resources/logback-test.xml` | Removes cross-project configuration coupling (required for clean Configuration Cache / Project Isolation). |
| **Build performance** | `org.gradle.configureondemand=true` (legacy/incubating) | `org.gradle.caching=true` + `org.gradle.configuration-cache=true` | Gradle caches the configured task graph; repeat `./gradlew build` runs finish in ~300 ms (`Configuration cache entry reused`). |
| **Root build script** | Empty `build.gradle.kts` | Removed | Modern multi-module Gradle builds do not need a root `build.gradle.kts` when conventions live in `build-logic/`. |

---

## Detailed Breakdown: Why Each Upgrade Matters

### 1. Replacing `buildSrc/` with `build-logic/`
`buildSrc/` is a special Gradle directory that automatically compiles before the main build and puts its compiled classes onto the buildscript classpath of **every** project in the build. Because of that tight coupling:
- Any edit inside `buildSrc/` invalidates task up-to-date checks and build cache entries across *all* modules.
- `buildSrc/` does not compose cleanly with multi-repo or composite builds.

With an included build registered in `settings.gradle.kts`:
```kotlin
pluginManagement {
    includeBuild("build-logic")
    ...
}
```
Gradle treats `build-logic/` as an ordinary plugin build. Only modules that actually apply a changed plugin are affected, and IDE sync + build caching work much more reliably.

### 2. Centralizing Dependencies in `gradle/libs.versions.toml`
Instead of hunting through multiple `build.gradle.kts` files for version strings:
- All versions live in one declarative file: [`gradle/libs.versions.toml`](gradle/libs.versions.toml).
- Subprojects get type-safe accessors automatically (`libs.jackson.databind`, `libs.jsch`, `libs.logback.classic`).
- `build-logic/settings.gradle.kts` imports the exact same `../gradle/libs.versions.toml`, so convention plugins (`nas.java-common`, `nas.javafx`) and subprojects can never drift out of sync.

### 3. Extracting a Dedicated `nas.javafx` Convention Plugin
Previously, both `nasGui/build.gradle.kts` and `application/build.gradle.kts` repeated ~20 lines of platform detection and `javafx-base`/`controls`/`graphics`/`fxml` dependencies—and relied on Gradle's internal `org.gradle.nativeplatform.platform.internal.DefaultNativePlatform` class.

Now `nasGui/build.gradle.kts` is just:
```kotlin
plugins {
    id("nas.java-library")
    id("nas.javafx")
}

dependencies {
    implementation(projects.iloCore)
}
```
And `build-logic/src/main/kotlin/nas.javafx.gradle.kts` resolves the JavaFX classifier (`linux`, `linux-aarch64`, `win`, `mac`, `mac-aarch64`) cleanly using standard Java system properties.

### 4. Enabling Configuration Cache & Build Cache
In `gradle.properties`:
```properties
org.gradle.parallel=true
org.gradle.caching=true
org.gradle.configuration-cache=true
```
Configuration Cache serializes the resolved task graph so Gradle skips the entire configuration phase when build scripts haven't changed—cutting incremental builds from several seconds down to ~0.3 seconds. Removing cross-project mutation (`subprojects { ... }` / cross-project `processTestResources` hooks) makes the build clean and ready for future Gradle Project Isolation as well.
