fun main() {
    while (true) {
        val line = readLineFromStdin() ?: break
        println("Wasm received: $line")
    }
}
