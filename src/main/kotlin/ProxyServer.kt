package org.cache.proxy

import com.fasterxml.jackson.databind.SerializationFeature
import io.ktor.serialization.jackson.jackson
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.*
import io.ktor.server.routing.*
import java.time.LocalDateTime


class ProxyServer(private val port: Int = 8080) {

    private fun log(message: String) {
        println("[${LocalDateTime.now()}] SERVER-$port: $message")
    }

    fun start() {
        log("Server started on port $port...")

        embeddedServer(Netty, port = port, host = "0.0.0.0") {
            install(ContentNegotiation) {
                jackson {
                    enable(SerializationFeature.INDENT_OUTPUT)
                }
            }

            intercept(ApplicationCallPipeline.Call) {
                val startTime = System.currentTimeMillis()
                val method = call.request.httpMethod.value
                val path = call.request.path()
                val clientIP = call.request.headers["X-Forwarded-For"]
                    ?: call.request.headers["X-Real-IP"]
                    ?: call.request.local.remoteHost
                val userAgent = call.request.headers["User-Agent"] ?: "Unknown"

                // Log incoming request
                log("📝 INTERCEPTED: $method $path from $clientIP")
                log("🌐 User-Agent: $userAgent")

                // Example: Block requests from specific IPs
                if (clientIP == "192.168.1.100") {
                    log("❌ BLOCKED: Request from banned IP $clientIP")
                    call.respondText("Access Denied", status = io.ktor.http.HttpStatusCode.Forbidden)
                    return@intercept // Stop processing here
                }

                // Example: Add custom headers to all responses
                call.response.headers.append("X-Proxy-Server", "ProxyServer-$port")
                call.response.headers.append("X-Request-ID", java.util.UUID.randomUUID().toString())

                // Example: Log request headers for debugging
                if (path.startsWith("/debug")) {
                    log("🔍 DEBUG MODE - Headers: ${call.request.headers.names().joinToString(", ")}")
                    call.request.headers.forEach { name, values ->
                        log("    $name: ${values.joinToString(", ")}")
                    }
                }


                // Continue processing the request
                proceed()


                // This runs AFTER the response is generated
                val duration = System.currentTimeMillis() - startTime
                val statusCode = call.response.status()?.value ?: "Unknown"
                log("📤 RESPONSE: $method $path -> $statusCode (${duration}ms)")
            }


            routing {
                get("/") {

                    log("GET / - Hello World request")
                    call.respondText("Hello world")
                }
                get("/user"){
                    log("Get /user - user Info request")
                    call.respondText("This is vedant")
                }
            }
        }.start(wait = true)
    }
}

