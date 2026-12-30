package com.daygle.aicamera.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class NotRepeatedTest {
    /** A server that answers a GET, then drops the connection on every POST. */
    @Test
    fun aRequestWhoseConnectionDropsIsSentOnce() {
        val posts = CopyOnWriteArrayList<String>()
        ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                while (true) {
                    // Closed at the end of the test.
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) {
                        socket.use {
                            val buffer = ByteArray(8192)
                            while (true) {
                                val read = it.getInputStream().read(buffer)
                                if (read < 0) break
                                val text = String(buffer, 0, read)
                                if (!text.startsWith("GET")) {
                                    posts += text
                                    break
                                }
                                it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                            }
                        }
                    }
                }
            }
            val client = OkHttpClient()
            val url = "http://127.0.0.1:${server.localPort}/"
            // Leaves a connection to reuse, which is when OkHttp would try again.
            client.newCall(Request.Builder().url(url).build()).execute().close()
            val post = Request.Builder().url(url).post("{}".toRequestBody("application/json".toMediaType())).build()
            val failure = runCatching { client.newCall(post.notRepeated()).execute().close() }.exceptionOrNull()
            assertTrue("$failure", failure is IOException)
        }
        assertEquals(1, posts.size)
        assertTrue(posts.single().contains("Content-Type: application/json"))
    }
}
