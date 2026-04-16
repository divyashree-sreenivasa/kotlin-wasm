@file:OptIn(UnsafeWasmMemoryApi::class)

import kotlin.wasm.WasmImport
import kotlin.wasm.unsafe.Pointer
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.withScopedMemoryAllocator

// errno = fd_read(fd, *iovs, iovs_len, *nread)   — WASI snapshot preview1
@OptIn(ExperimentalWasmInterop::class)
@WasmImport("wasi_snapshot_preview1", "fd_read")
private external fun wasiFdRead(fd: Int, iovsPtr: Int, iovsLen: Int, nReadPtr: Int): Int

private const val STDIN_FD = 0

/**
 * Read one line from stdin.
 * Returns null at EOF or on a read error.
 *
 * Reads one byte at a time so we never consume bytes past the newline —
 * WASI preview1 has no peek, and over-reading would silently drop data.
 */
fun readLineFromStdin(): String? = withScopedMemoryAllocator { alloc ->
    val byteBuf  = alloc.allocate(1)   // 1-byte receive buffer
    val iovec    = alloc.allocate(8)   // iovec: { buf_ptr: i32, buf_len: i32 }
    val nReadPtr = alloc.allocate(4)   // out-param: bytes read

    // Initialise the iovec once; it doesn't change between iterations.
    Pointer(iovec.address).storeInt(byteBuf.address.toInt())        // buf_ptr
    Pointer((iovec + 4u).address).storeInt(1)                       // buf_len = 1

    val bytes = ArrayList<Byte>(64)
    while (true) {
        val errno = wasiFdRead(STDIN_FD, iovec.address.toInt(), 1, nReadPtr.address.toInt())
        if (errno != 0) return@withScopedMemoryAllocator if (bytes.isEmpty()) null else bytes.toUtf8String()

        val n = Pointer(nReadPtr.address).loadInt()
        if (n == 0) return@withScopedMemoryAllocator if (bytes.isEmpty()) null else bytes.toUtf8String()

        val b = Pointer(byteBuf.address).loadByte()
        when (b.toInt()) {
            '\n'.code -> return@withScopedMemoryAllocator bytes.toUtf8String()
            '\r'.code -> { /* ignore CR so CRLF line endings work */ }
            else      -> bytes.add(b)
        }
    }
    @Suppress("UNREACHABLE_CODE") null
}

private fun ArrayList<Byte>.toUtf8String(): String = ByteArray(size) { this[it] }.decodeToString()
