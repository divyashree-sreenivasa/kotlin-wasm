@file:OptIn(ExperimentalWasmDsl::class)

import de.undercouch.gradle.tasks.download.Download
import org.gradle.api.internal.file.archive.compression.CompressedReadableResource
import org.gradle.api.internal.file.archive.compression.URIBuilder
import org.gradle.internal.os.OperatingSystem
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsExec
import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.Locale

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.undercouchDownload) apply false
}

buildscript {
    dependencies {
        // Gradle's tarTree can't read .xz natively; this puts the tukaani
        // XZ library on the buildscript classpath so XzArchiver can use it.
        classpath("org.tukaani:xz:1.10")
    }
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

// ─── Cross-platform Wasmtime download/unpack ─────────────────────────
//   Adapted from Kotlin/kotlin-wasm-wasi-template. Trimmed to the
//   subset we need.
// ─────────────────────────────────────────────────────────────────────

private enum class OsName { LINUX, MAC, WINDOWS, UNKNOWN }
private enum class OsArch { X86_64, ARM64 }
private data class OsType(val name: OsName, val arch: OsArch)

private val currentOs: OsType = run {
    val g = OperatingSystem.current()
    val name = when {
        g.isMacOsX  -> OsName.MAC
        g.isLinux   -> OsName.LINUX
        g.isWindows -> OsName.WINDOWS
        else        -> OsName.UNKNOWN
    }
    val arch = when (System.getProperty("os.arch").lowercase(Locale.ROOT)) {
        "aarch64", "arm64" -> OsArch.ARM64
        else               -> OsArch.X86_64
    }
    OsType(name, arch)
}

private val wasmtimeVersion  = "40.0.0"
private val wasmtimeSuffix   = when (currentOs) {
    OsType(OsName.LINUX,   OsArch.X86_64) -> "x86_64-linux"
    OsType(OsName.LINUX,   OsArch.ARM64)  -> "aarch64-linux"
    OsType(OsName.MAC,     OsArch.X86_64) -> "x86_64-macos"
    OsType(OsName.MAC,     OsArch.ARM64)  -> "aarch64-macos"
    OsType(OsName.WINDOWS, OsArch.X86_64) -> "x86_64-windows"
    else -> error("Unsupported host for Wasmtime: $currentOs")
}
private val wasmtimeArtifact = "wasmtime-v$wasmtimeVersion-$wasmtimeSuffix"
private val wasmtimeArchive  =
    if (currentOs.name == OsName.WINDOWS) "$wasmtimeArtifact.zip"
    else "$wasmtimeArtifact.tar.xz"

private val toolsDir = layout.buildDirectory.dir("tools")

private val wasmtimeDownload = tasks.register<Download>("wasmtimeDownload") {
    src("https://github.com/bytecodealliance/wasmtime/releases/download/v$wasmtimeVersion/$wasmtimeArchive")
    dest(toolsDir.map { it.file(wasmtimeArchive).asFile })
    overwrite(false)
}

private val wasmtimeUnpack = tasks.register<Copy>("wasmtimeUnpack") {
    dependsOn(wasmtimeDownload)
    val archive = wasmtimeDownload.get().dest
    from(if (archive.extension == "zip") zipTree(archive) else tarTree(XzArchiver(archive)))
    into(toolsDir.map { it.asFile })
}

// Minimal CompressedReadableResource so Gradle's tarTree can stream .tar.xz.
// Uses org.tukaani:xz declared in buildscript above.
private class XzArchiver(private val file: File) : CompressedReadableResource {
    override fun read(): InputStream = org.tukaani.xz.XZInputStream(file.inputStream().buffered())
    override fun getURI(): URI = URIBuilder(file.toURI()).schemePrefix("xz:").build()
    override fun getBackingFile(): File = file
    override fun getBaseName(): String = file.name
    override fun getDisplayName(): String = file.path
}

val wasmtimeBin: Provider<String> = providers.provider {
    toolsDir.get().asFile
        .resolve(wasmtimeArtifact)
        .resolve(if (currentOs.name == OsName.WINDOWS) "wasmtime.exe" else "wasmtime")
        .absolutePath
}

tasks.register<Exec>("runWasmWasmtime") {
    group = "application"
    description = "Compile to Wasm and run on Wasmtime (auto-downloaded on first run)."
    dependsOn("compileProductionExecutableKotlinWasmWasi", wasmtimeUnpack)

    val wasmFile = layout.buildDirectory
        .dir("compileSync/wasmWasi/main/productionExecutable/kotlin")
        .map { it.asFileTree.matching { include("*.wasm") }.singleFile }

    standardInput = System.`in`

    doFirst {
        executable = wasmtimeBin.get()
        args(
            "run",
            "-W", "function-references,gc,exceptions",
            wasmFile.get().absolutePath
        )
    }
}
