plugins { kotlin("jvm") }

kotlin { jvmToolchain(21) }

val platform = when {
    System.getProperty("os.name").startsWith("Mac") -> "macos"
    System.getProperty("os.name").startsWith("Windows") -> "windows"
    else -> "linux"
}
val arm = System.getProperty("os.arch") in listOf("arm64", "aarch64")
val classifier = "natives-" + platform + if (arm) "-arm64" else ""
val lwjglVersion = providers.gradleProperty("lwjglVersion").get()

dependencies {
    implementation(project(":shared"))
    implementation("org.joml:joml:1.10.8")
    for (module in listOf("lwjgl", "lwjgl-bgfx", "lwjgl-glfw")) {
        implementation("org.lwjgl:$module:$lwjglVersion")
        runtimeOnly("org.lwjgl:$module:$lwjglVersion:$classifier")
    }
    testImplementation(kotlin("test"))
}

tasks.test {
    // GPU integration tests require access to the actual desktop/Metal device.
    systemProperty("viewer360.gpu", providers.gradleProperty("gpu").orElse("false").get())
    systemProperty("viewer360.frames", layout.buildDirectory.dir("frames").get().asFile.absolutePath)
    if (System.getenv("VIEWER360_ASSETS") != null) outputs.upToDateWhen { false }
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
}
