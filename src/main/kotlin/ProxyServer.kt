package org.cache.proxy
import com.fasterxml.jackson.databind.SerializationFeature
import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.jackson.jackson
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation as ServerContentNegotiation
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import java.time.LocalDateTime
import io.ktor.client.engine.okhttp.*



class ProxyServer(
    private val port: Int = 8080,
    private val url: String = "https://dummyjson.com/products/1"
) {
    private val client = HttpClient(OkHttp) {
        install(ContentNegotiation) { jackson() }

        engine {
            config {
                followRedirects(true)
                retryOnConnectionFailure(true)
                // you can add OkHttp timeouts if needed:
//                connectTimeout(10_000)
//                readTimeout(15_000)
//                writeTimeout(15_000)
            }
        }
    }


    private val cache = mutableMapOf<String, String>() // cache map.
    private fun log(message: String) {
        println("[${LocalDateTime.now()}] SERVER-$port: $message")
    }

    private fun  generateCacheKey(method : HttpMethod , path : String) : String{
        return "${method.value} $path"
    }

    fun start() {
        log("Server started on port $port...")

        embeddedServer(Netty, port = port, host = "0.0.0.0") {
            install(ServerContentNegotiation) {
                jackson { enable(SerializationFeature.INDENT_OUTPUT) }
            }

            intercept(ApplicationCallPipeline.Call) {
                val startTime = System.currentTimeMillis()
                val requestMethod: HttpMethod = call.request.httpMethod
                val path = call.request.path()
                val clientIP = call.request.headers["X-Forwarded-For"]
                    ?: call.request.headers["X-Real-IP"]
                    ?: call.request.local.remoteHost
                val userAgent = call.request.headers["User-Agent"] ?: "Unknown"

                // Log incoming request
                log("📝 INTERCEPTED: ${requestMethod.value} $path from $clientIP")
                log("🌐 User-Agent: $userAgent")

//                val cacheKey = generateCacheKey(requestMethod, path)
//                log("🔑 Generated cache key: $cacheKey")
//
//                // ✅ 1. Check cache
//                val cachedResponse = cache[cacheKey]
//                if (cachedResponse != null) {
//                    log("⚡ CACHE HIT: $cacheKey")
//                    call.respondText(
//                        cachedResponse,
//                        contentType = ContentType.Application.Json,
//                        status = HttpStatusCode.OK
//                    )
//                    return@intercept
//                }
//
//                // ❌ Not cached → proxy request
//                val proxiedResponse = client.request("$url") {
//                    method = requestMethod
//                    call.request.headers.forEach { key, values ->
//                        if (!key.equals("Host", ignoreCase = true)) header(key, values)
//                    }
//                    if (requestMethod in listOf(HttpMethod.Post, HttpMethod.Put, HttpMethod.Patch)) {
//                        val bodyText = call.receiveText()
//                        if (bodyText.isNotBlank()) {
//                            setBody(bodyText)
//                            contentType(call.request.contentType() ?: ContentType.Application.Json)
//                        }
//                    }
//                }
//
//                val responseBody = proxiedResponse.bodyAsText()
//
//                // ✅ 2. Store in cache
//                cache[cacheKey] = responseBody
//                log("📦 CACHE STORE: $cacheKey")
//
//                call.respondText(
//                    responseBody,
//                    contentType = proxiedResponse.contentType() ?: ContentType.Application.Json,
//                    status = proxiedResponse.status
//                )
//                check in map if yes , send the response.
//                else forward the req to the actual server and intercept the response again and store
//                 it in the map


                try {
                    val proxiedResponse = client.request(url) {
                        method = requestMethod

                        // forward headers except Host
                        call.request.headers.forEach { key, values ->
                            if (!key.equals("Host", ignoreCase = true)) {
                                header(key, values)
                            }
                        }

                        // forward body if present
                        if (requestMethod in listOf(HttpMethod.Post, HttpMethod.Put, HttpMethod.Patch)) {
                            val bodyText = call.receiveText()
                            if (bodyText.isNotBlank()) {
                                setBody(bodyText)
                                contentType(call.request.contentType() ?: ContentType.Application.Json)
                            }
                        }
                    }

                    val responseBody = proxiedResponse.bodyAsText()

                    // add proxy info header
                    call.response.headers.append("X-Proxied-From", url)

                    call.respondText(
                        responseBody,
                        contentType = proxiedResponse.contentType() ?: ContentType.Application.Json,
                        status = proxiedResponse.status
                    )

                    val duration = System.currentTimeMillis() - startTime
                    log("✅ PROXIED: ${requestMethod.value} $path -> ${proxiedResponse.status} (${duration}ms)")

                    return@intercept
                } catch (e: Exception) {
                    log("❌ PROXY ERROR: ${e.message}")
                    call.respond(HttpStatusCode.BadGateway, mapOf("error" to "Proxy failed"))
                    return@intercept
                }
            }

            routing {
                get("/") {

                    log("GET / - Hello World request")
                    call.respondText("Hello world")
                }
                get("/user") {
                    log("GET /user - user Info request")
                    call.respondText("This is vedant")
                }
            }
        }.start(wait = true)
    }
}
