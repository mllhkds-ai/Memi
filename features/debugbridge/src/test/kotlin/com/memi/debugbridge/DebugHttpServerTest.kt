package com.memi.debugbridge

import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DebugHttpServerTest {

    @Test
    fun `health rejects missing token`() {
        val server = server { request ->
            DebugHttpResponse.json(
                200,
                buildJsonObject {
                    put("ok", true)
                    put("path", request.path)
                },
            )
        }
        server.start()
        try {
            val response = request(
                server.boundPort,
                "GET /v1/health HTTP/1.1\r\nHost: localhost\r\n\r\n",
            )
            assertTrue(response.startsWith("HTTP/1.1 401"), response)
            assertTrue(response.contains("UNAUTHORIZED"), response)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `authorized get returns handler json`() {
        val server = server { request ->
            DebugHttpResponse.json(
                200,
                buildJsonObject {
                    put("ok", true)
                    put("path", request.path)
                },
            )
        }
        server.start()
        try {
            val response = request(
                server.boundPort,
                "GET /v1/health HTTP/1.1\r\nHost: localhost\r\n" +
                    "Authorization: Bearer $TOKEN\r\n\r\n",
            )
            assertTrue(response.startsWith("HTTP/1.1 200"), response)
            assertTrue(response.contains("\"path\":\"/v1/health\""), response)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `post body is passed to handler`() {
        var received = ""
        val server = server { request ->
            received = request.bodyText
            DebugHttpResponse.json(200, buildJsonObject { put("ok", true) })
        }
        server.start()
        try {
            val body = """{"name":"app.health","args":{}}"""
            val response = request(
                server.boundPort,
                "POST /v1/commands HTTP/1.1\r\nHost: localhost\r\n" +
                    "Authorization: Bearer $TOKEN\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${body.toByteArray().size}\r\n\r\n$body",
            )
            assertTrue(response.startsWith("HTTP/1.1 200"), response)
            assertEquals(body, received)
        } finally {
            server.stop()
        }
    }

    private fun server(handler: (DebugHttpRequest) -> DebugHttpResponse): DebugHttpServer =
        DebugHttpServer(0, TOKEN, handler)

    private fun request(port: Int, text: String): String {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            socket.getOutputStream().apply {
                write(text.toByteArray(Charsets.UTF_8))
                flush()
            }
            return socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        }
    }

    private companion object {
        const val TOKEN = "test-token-0123456789abcdef"
    }
}
