package com.memi.debugbridge

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class DebugHttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    val bodyText: String get() = body.toString(Charsets.UTF_8)

    fun header(name: String): String? = headers[name.lowercase()]
}

internal data class DebugHttpResponse(
    val status: Int,
    val body: ByteArray,
    val contentType: String = "application/json; charset=utf-8",
) {
    companion object {
        fun json(status: Int, body: JsonObject): DebugHttpResponse =
            DebugHttpResponse(status, body.toString().toByteArray(Charsets.UTF_8))
    }
}

/**
 * 极简 loopback HTTP/1.1 服务。
 *
 * 只支持 `Content-Length` 请求体、`Connection: close`，不支持 chunked / keep-alive。
 * 这是调试工具，不是通用服务器：代码量和 Android 兼容性比吞吐重要。
 */
internal class DebugHttpServer(
    private val port: Int,
    private val token: String,
    private val handler: (DebugHttpRequest) -> DebugHttpResponse,
    private val logger: (String) -> Unit = {},
) {
    private val running = AtomicBoolean(false)
    private val workers = Executors.newFixedThreadPool(WORKER_THREADS) { runnable ->
        Thread(runnable, "memi-debug-http").apply { isDaemon = true }
    }
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    @Volatile
    var boundPort: Int = -1
        private set

    /** 绑定失败会抛 [java.net.BindException]；由安装器负责换端口。 */
    fun start() {
        if (running.get()) return
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
        socket.soTimeout = ACCEPT_TIMEOUT_MS
        serverSocket = socket
        boundPort = socket.localPort
        running.set(true)
        acceptThread = Thread({ acceptLoop(socket) }, "memi-debug-accept").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        workers.shutdownNow()
        workers.awaitTermination(2, TimeUnit.SECONDS)
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running.get()) {
            val client = try {
                socket.accept()
            } catch (_: SocketTimeoutException) {
                continue
            } catch (error: Exception) {
                if (running.get()) logger("accept failed: ${error.message}")
                break
            }
            workers.execute { handle(client) }
        }
    }

    private fun handle(client: Socket) {
        client.use { socket ->
            try {
                socket.soTimeout = SOCKET_TIMEOUT_MS
                val request = try {
                    readRequest(socket.getInputStream())
                } catch (error: BadRequest) {
                    writeResponse(socket, DebugHttpResponse.json(error.status, errorEnvelope(
                        code = "BAD_REQUEST",
                        message = error.message ?: "请求格式不正确",
                        meta = meta("http"),
                    )))
                    return
                } ?: return
                val started = System.nanoTime()
                val response = if (!authorized(request)) {
                    DebugHttpResponse.json(
                        401,
                        errorEnvelope(
                            code = "UNAUTHORIZED",
                            message = "token 不正确",
                            hint = "用 adb exec-out run-as <pkg> cat files/debug_bridge/token 读取",
                            meta = meta("http"),
                        ),
                    )
                } else {
                    try {
                        handler(request)
                    } catch (error: Exception) {
                        logger("handler failed: ${error.message}")
                        DebugHttpResponse.json(
                            500,
                            errorEnvelope(
                                code = "INTERNAL",
                                message = error.message ?: error::class.simpleName.orEmpty(),
                                meta = meta("http"),
                            ),
                        )
                    }
                }
                writeResponse(socket, response)
                logger(
                    "${request.method} ${request.path} -> ${response.status} " +
                        "(${(System.nanoTime() - started) / 1_000_000}ms)",
                )
            } catch (error: Exception) {
                logger("connection closed: ${error.message}")
            }
        }
    }

    private fun readRequest(input: InputStream): DebugHttpRequest? {
        val headerBlock = readHeaderBlock(input) ?: return null
        val lines = headerBlock.split("\r\n")
        if (lines.isEmpty()) throw BadRequest(400, "请求为空")
        val requestLine = lines.first().split(" ")
        if (requestLine.size < 2) throw BadRequest(400, "请求行不完整")
        val method = requestLine[0].uppercase()
        if (method != "GET" && method != "POST") throw BadRequest(405, "只支持 GET/POST")
        val target = requestLine[1]
        val headers = mutableMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val separator = line.indexOf(':')
            if (separator <= 0) return@forEach
            val name = line.substring(0, separator).trim().lowercase()
            val value = line.substring(separator + 1).trim()
            headers[name] = headers[name]?.let { "$it, $value" } ?: value
        }
        if (headers["transfer-encoding"] != null) throw BadRequest(400, "不支持 chunked 请求体")
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        if (contentLength < 0) throw BadRequest(400, "Content-Length 不合法")
        if (contentLength > MAX_BODY_BYTES) throw BadRequest(413, "请求体过大")
        val body = ByteArray(contentLength)
        var read = 0
        while (read < contentLength) {
            val count = input.read(body, read, contentLength - read)
            if (count < 0) throw BadRequest(400, "请求体不完整")
            read += count
        }
        val rawPath = target.substringBefore('?')
        val query = parseQuery(target.substringAfter('?', ""))
        return DebugHttpRequest(method, rawPath, query, headers, body)
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split('&')
            .mapNotNull { part ->
                val separator = part.indexOf('=')
                if (separator < 0) return@mapNotNull null
                val key = decode(part.substring(0, separator))
                val value = decode(part.substring(separator + 1))
                key to value
            }
            .toMap()
    }

    private fun decode(value: String): String = runCatching {
        URLDecoder.decode(value, Charsets.UTF_8.name())
    }.getOrDefault(value)

    private fun readHeaderBlock(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        var h0 = -1
        var h1 = -1
        var h2 = -1
        var h3 = -1
        while (buffer.size() < MAX_HEADER_BYTES) {
            val value = input.read()
            if (value < 0) return null
            buffer.write(value)
            h0 = h1
            h1 = h2
            h2 = h3
            h3 = value
            if (h0 == '\r'.code && h1 == '\n'.code && h2 == '\r'.code && h3 == '\n'.code) {
                val bytes = buffer.toByteArray()
                return bytes.copyOfRange(0, bytes.size - 4).toString(Charsets.UTF_8)
            }
        }
        throw BadRequest(431, "请求头过大")
    }

    private fun authorized(request: DebugHttpRequest): Boolean {
        val provided = request.header("authorization").orEmpty()
        val expected = "Bearer $token"
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    private fun writeResponse(socket: Socket, response: DebugHttpResponse) {
        val output = socket.getOutputStream()
        val header = buildString {
            append("HTTP/1.1 ${response.status} ${reason(response.status)}\r\n")
            append("Content-Type: ${response.contentType}\r\n")
            append("Content-Length: ${response.body.size}\r\n")
            append("Connection: close\r\n")
            append("Cache-Control: no-store\r\n")
            append("\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        output.write(response.body)
        output.flush()
    }

    private fun meta(command: String): JsonObject = buildJsonObject {
        put("apiVersion", DEBUG_API_VERSION)
        put("command", command)
    }

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        431 -> "Request Header Fields Too Large"
        500 -> "Internal Server Error"
        else -> "OK"
    }

    private class BadRequest(val status: Int, message: String) : Exception(message)
    private companion object {
        const val WORKER_THREADS = 6
        const val MAX_HEADER_BYTES = 32 * 1024
        const val MAX_BODY_BYTES = 8 * 1024 * 1024
        const val ACCEPT_TIMEOUT_MS = 1_000
        const val SOCKET_TIMEOUT_MS = 30_000
    }
}
