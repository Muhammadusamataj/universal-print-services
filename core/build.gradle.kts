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
