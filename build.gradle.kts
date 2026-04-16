@file:OptIn(ExperimentalWasmDsl::class)

import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsExec

plugins {
    alias(libs.plugins.kotlinMultiplatform)
}

repositories { mavenCentral() }

kotlin {
    wasmWasi {
        nodejs()
        binaries.executable()
    }
}

// Forward Gradle's stdin to the Node subprocess so piped input flows through.
tasks.named<NodeJsExec>("wasmWasiNodeProductionRun") {
    standardInput = System.`in`
}

tasks.register("runWasm") {
    group = "application"
    description = "Compile to Wasm and run on Node.js."
    dependsOn("wasmWasiNodeProductionRun")
}
