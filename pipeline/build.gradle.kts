plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core-model"))
    testImplementation(libs.junit)
}

tasks.register<JavaExec>("rawPipelineBenchmark") {
    group = "verification"
    description = "Runs deterministic RAW reference/optimized fixtures and exports JSON."
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.crudocam.pipeline.RawPipelineBenchmarkKt")
    val fixture = providers.gradleProperty("fixture").orElse("exact-rggb")
    val warmup = providers.gradleProperty("warmup").orElse("1")
    val iterations = providers.gradleProperty("iterations").orElse("5")
    val output = providers.gradleProperty("output").orElse(
        layout.buildDirectory.file("reports/raw-pipeline-benchmark.json").get().asFile.absolutePath,
    )
    args(
        "--fixture=${fixture.get()}",
        "--warmup=${warmup.get()}",
        "--iterations=${iterations.get()}",
        "--output=${output.get()}",
    )
}
