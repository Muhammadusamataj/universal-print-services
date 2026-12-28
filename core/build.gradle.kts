plugins { id("org.jetbrains.kotlin.jvm") }
kotlin { jvmToolchain(17) }
dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.register<JavaExec>("generateSamples") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("app.uprint.core.tools.TestPageMainKt")
    args(layout.buildDirectory.dir("generated-samples").get().asFile.absolutePath)
}

// Runs the pure-Kotlin DocumentCleaner on real document photos and writes before/after metrics.
// Usage: ./gradlew :core:photoBatch -PphotoBatchInput="C:\photos" [-PphotoBatchOut="..."]
tasks.register<JavaExec>("photoBatch") {
    group = "verification"
    description = "Batch-evaluates the print/document cleaner on a folder (or one file) of real JPG/PNG photos."
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("app.uprint.core.tools.PhotoBatchMainKt")
    val input = providers.gradleProperty("photoBatchInput")
        .orElse(rootProject.layout.projectDirectory.dir("samples/photos").asFile.absolutePath)
    val output = providers.gradleProperty("photoBatchOut")
        .orElse(layout.buildDirectory.dir("photo-batch").get().asFile.absolutePath)
    args(input.get(), output.get())
}
