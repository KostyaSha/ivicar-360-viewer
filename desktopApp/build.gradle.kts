plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":renderer-bgfx-jvm"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material)
    implementation(compose.foundation)
    implementation(compose.ui)
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("org.apache.commons:commons-compress:1.28.0")
    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation(kotlin("test"))
}

val viewerMainClass = "io.viewer360.desktop.MainKt"
compose.desktop {
    application {
        mainClass = viewerMainClass
        javaHome = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }.get().metadata.installationPath.asFile.absolutePath
    }
}

tasks.register<JavaExec>("downloadModels") {
    group = "application"
    description = "List public catalog entries or download selected model IDs to the user library."
    mainClass.set("io.viewer360.desktop.DownloadModels")
    classpath = sourceSets.main.get().runtimeClasspath
}

// Fetch other platforms only for the cross-platform distribution tasks.
val universalNatives = configurations.create("universalNatives") {
    isCanBeConsumed = false
    isTransitive = false
}
val lwjglVersion = providers.gradleProperty("lwjglVersion").get()
dependencies {
    for (platform in listOf("windows", "macos", "macos-arm64", "linux", "linux-arm64")) {
        for (module in listOf("lwjgl", "lwjgl-bgfx", "lwjgl-glfw")) {
            universalNatives("org.lwjgl:$module:$lwjglVersion:natives-$platform")
        }
        // The macOS Skiko JAR contains both Intel and Apple Silicon libraries.
        if (platform == "macos") continue
        val skikoPlatform = if (platform.endsWith("-arm64")) platform else "$platform-x64"
        universalNatives("org.jetbrains.skiko:skiko-awt-runtime-$skikoPlatform:0.9.22.2")
    }
}

val distributionLibraries = configurations.runtimeClasspath.get().filter {
    // Drop the second copy when building on an Intel Mac.
    !it.name.startsWith("skiko-awt-runtime-macos-x64-")
} + universalNatives

// A relative Class-Path keeps java -jar working from any directory. The native
// JARs keep their original names, resources and integrity checks.
val launcherJar = tasks.register<Jar>("launcherJar") {
    archiveFileName.set("360-Viewer.jar")
    destinationDirectory.set(layout.buildDirectory.dir("launcher"))
    from(sourceSets.main.get().output)
    val libraryPaths = distributionLibraries.elements.map { files ->
        files.map { "lib/${it.asFile.name}" }.sorted().joinToString(" ")
    }
    manifest.attributes("Main-Class" to viewerMainClass, "Class-Path" to libraryPaths)
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.register<Zip>("distZip") {
    group = "distribution"
    description = "Package the viewer, launchers and libraries for Windows, macOS and Linux."
    archiveFileName.set("360-Viewer-dist.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    duplicatesStrategy = DuplicatesStrategy.FAIL
    into("360-Viewer") {
        from(launcherJar)
        from("src/dist/360-Viewer.bat", "src/dist/README.txt")
        from("src/dist/360-Viewer.sh") {
            filePermissions { unix("0755") }
        }
        into("lib") { from(distributionLibraries) }
    }
}

tasks.register<Jar>("universalJar") {
    group = "distribution"
    description = "Build one executable JAR for Windows, macOS and Linux."
    archiveFileName.set("360-Viewer.jar")
    manifest.attributes("Main-Class" to viewerMainClass, "Multi-Release" to "true")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets.main.get().output)
    dependsOn(distributionLibraries)
    for (dependency in distributionLibraries.sortedBy { it.name }) {
        from(zipTree(dependency)) {
            exclude("META-INF/MANIFEST.MF", "META-INF/INDEX.LIST", "**/module-info.class",
                "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
            filesMatching(listOf("META-INF/LICENSE*", "META-INF/NOTICE*")) {
                path = "META-INF/notices/${dependency.name}/$name"
            }
        }
    }
}

tasks.test {
    systemProperty("viewer360.storage", layout.buildDirectory.dir("test-storage").get().asFile.absolutePath)
    systemProperty("viewer360.views", layout.buildDirectory.dir("views").get().asFile.absolutePath)
    val gpu = providers.gradleProperty("gpu").orElse("false").get().toBoolean()
    systemProperty("viewer360.gpu", gpu)
    systemProperty("viewer360.live", providers.gradleProperty("live").orElse("false").get())
    if (gpu) forkEvery = 1 else exclude("**/ViewerTest.class")
    if (project.hasProperty("live") || System.getenv("VIEWER360_ASSETS") != null) outputs.upToDateWhen { false }
    testLogging { events("passed", "skipped", "failed") }
}
