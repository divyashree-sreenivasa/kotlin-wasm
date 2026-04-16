# Kotlin/Wasm + WASI Interactive Echo

A Kotlin/Wasm project targeting WASI that reads from `stdin` and echoes back to `stdout`.

---

## Quick Start
**Requirements:** JDK 11+. (Gradle, Kotlin, Node.js, and Wasmtime are downloaded automatically).

### 1. Run on Wasmtime (Best)
Wasmtime handles blocking I/O perfectly, allowing for a true interactive CLI experience.
```bash
./gradlew runWasmWasmtime --no-daemon --console=plain -q
```
*(Type a line, press Enter. Press Ctrl-D to exit).*

### 2. Run on Node.js
#### Piped input
```bash
printf 'hello\nworld\n' | ./gradlew -q runWasm
```
#### Console input (issue with exit after first line)
```bash
./gradlew runWasm --no-daemon --console=plain -q
```

### 3. Run the compiled binary directly
```bash
./gradlew compileProductionExecutableKotlinWasmWasi

build/tools/wasmtime-v40.0.0-*/wasmtime run \
  -W function-references,gc,exceptions \
  build/compileSync/wasmWasi/main/productionExecutable/kotlin/kotlin-wasm.wasm
```

---

## Architecture & Technical Insights

### 1. The Missing `readln()` & Custom System Calls
While `println()` works out of the box in `wasmWasi`, looking at the `kotlin-stdlib-wasm-wasi` source code reveals that input is not yet wired up:
> `public actual fun readln(): String = TODO("wasi")`

**Solution:** I implemented a custom `WasiStdin.kt` binding. Using `@WasmImport("wasi_snapshot_preview1", "fd_read")` and `withScopedMemoryAllocator`, I safely managed the `iovec` struct in Wasm linear memory to call the host environment directly.

### 2. Solving the "Over-reading" Problem
WASI Preview 1 lacks a `peek` function. If I requested 256 bytes but the user only typed "hi\n", the runtime would silently consume and drop the remaining bytes in the buffer.

**Solution:** The manual `fd_read` binding reads exactly **one byte at a time**. While slower for massive payloads, it is the safest way to ensure we stop exactly at `\n` without corrupting the stream for subsequent reads.

### 3. Runtime I/O Divergence: Node.js vs. Wasmtime
Initially, interactive input failed on Node.js but worked on Wasmtime. Debugging the execution chain revealed why:

* **Wasmtime (Blocking):** Performs a standard blocking POSIX `read()` on `stdin`. When a user hasn't typed yet, the thread waits.
* **Node.js (Non-blocking):** Node's event loop sets `stdin` to non-blocking. If `fd_read` fires before the user types, Node returns `EAGAIN` (0 bytes). The Kotlin code correctly interprets 0 bytes as `EOF` and exits prematurely.

This is why I built the `runWasmWasmtime` Gradle task (with a custom `.tar.xz` extractor) to guarantee a native, blocking CLI experience while still keeping the build automated.

### 4. Wasm Proposals & The Reactor Model
Kotlin/Wasm utilizes the WASI *Reactor* model (`_initialize`) rather than the *Command* model (`_start`). Also, it requires post-MVP proposals (`function-references`, `gc`, `exceptions`). I configured the Wasmtime runner to explicitly pass these flags so the `.wasm` binary runs without requiring the user to manually configure their local environment.

---

## Future Improvements
With more time and production requirements, I would iterate on the following:
* **Buffered `stdin`:** Implement a ring-buffer that reads in chunks and scans for `\n` internally to optimize I/O performance for large piped payloads.
* **Error Discrimination:** Currently, `readLineFromStdin()` returns `null` for both a clean `EOF` and a non-zero `errno`. A better version would show specific `wasi` I/O errors to the caller.
* **Version Catalog Pinning:** Move the hardcoded Wasmtime version (`"40.0.0"`) into `libs.versions.toml` to centralize all dependency management.