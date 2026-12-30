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

compose.desktop {
    application {
        mainClass = "io.viewer360.desktop.MainKt"
        javaHome = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }.get().metadata.installationPath.asFile.absolutePath
        nativeDistributions {
            packageName = "360 Viewer"
            packageVersion = providers.gradleProperty("viewerVersion").getOrElse("1.0.1")
            modules("jdk.unsupported", "java.logging", "java.management", "jdk.crypto.ec")
        }
    }
}

// LWJGL uses the natives-<platform>.jar suffix to pair a native jar with its bindings.
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().configureEach {
    mangleJarFilesNames.set(false)
}

if (System.getProperty("os.name").startsWith("Mac")) {
    val nativeJars = configurations.runtimeClasspath.get().filter {
        it.name.startsWith("lwjgl") && it.name.contains("-natives-macos")
    }
    val stagedResources = layout.buildDirectory.dir("viewer-resources")
    val stageResources = tasks.register<Sync>("stageResources") {
        // Keep platform jars intact so LWJGL can verify and extract the native libraries.
        from(nativeJars) { into("common/lwjgl") }
        into(stagedResources)
    }
    compose.desktop.application.nativeDistributions {
        appResourcesRootDir.set(stagedResources)
    }
    tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(stageResources) }
    afterEvaluate {
        tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().configureEach {
            // jpackage already adds the staged jars to its classpath.
            val jars = project.files(files.from.toList()) - nativeJars
            files.setFrom(jars)
        }
    }
}

tasks.register<JavaExec>("downloadModels") {
    group = "application"
    description = "List public catalog entries or download selected model IDs to the user library."
    mainClass.set("io.viewer360.desktop.DownloadModels")
    classpath = sourceSets.main.get().runtimeClasspath
}

// Keep the regular app image native to its host. Only the standalone JAR
// needs the other operating systems' libraries and their integrity metadata.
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
        val skikoPlatform = if (platform.endsWith("-arm64")) platform else "$platform-x64"
        universalNatives("org.jetbrains.skiko:skiko-awt-runtime-$skikoPlatform:0.9.22.2")
    }
}

tasks.register<Jar>("universalJar") {
    group = "distribution"
    description = "Build one executable JAR for Windows, macOS and Linux."
    archiveFileName.set("360-Viewer.jar")
    manifest.attributes("Main-Class" to "io.viewer360.desktop.MainKt", "Multi-Release" to "true")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets.main.get().output)
    val runtime = configurations.runtimeClasspath.get()
    dependsOn(runtime)
    for (dependency in (runtime + universalNatives).sortedBy { it.name }) {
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
