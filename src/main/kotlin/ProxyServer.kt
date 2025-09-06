package org.cache.proxy

import com.fasterxml.jackson.databind.SerializationFeature
import io.ktor.serialization.jackson.jackson
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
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

            routing {
                get("/") {
                    log("GET / - Hello World request")
                    call.respondText("Hello world")
                }
            }
        }.start(wait = true)
    }
}

