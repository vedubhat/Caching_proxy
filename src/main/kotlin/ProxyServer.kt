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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Response
import picocli.CommandLine
import java.util.concurrent.ConcurrentHashMap


@CommandLine.Command(name = "caching-proxy" , mixinStandardHelpOptions = true , description = ["Set up the proxy on the entered port which caches response"])
class ProxyServer : Runnable {
    @CommandLine.Option(names = ["--port"] , description = ["Takes the port"], defaultValue = "8080")
    private var port: Int = 8080
    @CommandLine.Option(names = ["--origin"] , description = ["Takes the origin server"] , defaultValue ="https://dummyjson.com" )
    private var url : String = "https://dummyjson.com"
    @CommandLine.Option(names = ["--TTL"] , description = ["Takes time to live in seconds"] , defaultValue = "60")
    private var timeToLive : Long = 60

    private var client = HttpClient(OkHttp) {
        install(ContentNegotiation) { jackson() }
    }
    val cache = ConcurrentHashMap<String, CacheResponse>() // cache map.
    var miss = 0;
    var hit = 0;


    @CommandLine.Option(names = ["--clear-cache"] , description = ["clears the cache"])
    var clearCache : Boolean = false;
    @CommandLine.Option(names = ["--metrics"] , description = ["returns the metrics"])
    var Metrics : Boolean = false;
    override fun run(){
        if(clearCache){
            runBlocking {
                HttpClient().use { client ->
                    client.post("http://localhost:$port/clear-cache").bodyAsText()
                }
            }
        }
        if(Metrics){
            runBlocking {
                HttpClient().use { client ->
                    client.get("http://localhost:$port/metrics").bodyAsText()
                }
            }
        }
        else{
         start();
        }
    }
    fun start() {
        log("Server started on port $port...")
        embeddedServer(Netty, port = port, host = "0.0.0.0") {
            launch {
               clearStaleData()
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
                // check in map if yes , send the response.
                // else forward the req to the actual server and intercept the response again and store
                // it in the map
                try {
                    val cacheKey = generateCacheKey(requestMethod, path)
                    log("🔑 Generated cache key: $cacheKey")
                    if(requestMethod == HttpMethod.Get && path != "/clear-cache" && path != "/metrics") {
                        // ✅ 1. Check cache
                        val cachedResponse = cache[cacheKey]
                        if (cachedResponse != null && (System.currentTimeMillis() - cachedResponse.TTL) <= timeToLive * 1000) {
                           returnResponseFromCache(cacheKey , cache , call ,cachedResponse ,requestMethod , path , startTime)
                            return@intercept
                        }
                    }
                    else if(requestMethod == HttpMethod.Post && path == "/clear-cache"){
                        emptyCache(cache)
                        return@intercept
                    }

                    else if(requestMethod == HttpMethod.Get && path == "/metrics"){
//                        log("returning metrics");
//                        call.respondText(
//                            "{ Miss : $miss  , Hit : $hit}",
//                            contentType = ContentType.Application.Json,
//                            status = HttpStatusCode.OK
//                        )
//                        log("req sent")
                        proceed()
                        return@intercept
                    }

                    //Cache miss - forward req to server
                    handleCacheMiss(requestMethod , call , cache , cacheKey , path , startTime)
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
                post("/clear-cache") {
                    call.respondText("Cache cleared ✅")
                }
                get("/metrics"){
                    call.respondText(
                        "{ Miss : $miss  , Hit : $hit}",
                        contentType = ContentType.Application.Json,
                        status = HttpStatusCode.OK
                    )
                }

            }
        }.start(wait = true)
    }

    fun clearStaleData(){
        while (true) {
            runBlocking {
                delay(60_000) // run every minute
                val now = System.currentTimeMillis()
                cache.entries.removeIf { now - it.value.TTL > timeToLive }
            }
        }
    }
    fun returnResponseFromCache(cacheKey : String , cache : ConcurrentHashMap<String , CacheResponse> ,call: ApplicationCall , cachedResponse: CacheResponse ,requestMethod : HttpMethod , path: String , startTime : Long){
        log("⚡ CACHE HIT: $cacheKey")
        call.response.headers.append("X-Cache" , "Hit")
        runBlocking {
            call.respondText(
                cachedResponse.response,
                contentType = ContentType.Application.Json,
                status = HttpStatusCode.OK
            )
        }
        val duration = System.currentTimeMillis() - startTime
        log("✅ PROXIED: ${requestMethod.value} $path -> ${call.response.status()} (${duration}ms) ${call.response.headers.values("X-Cache")}")
        hit++;
    }
    fun emptyCache(cache : ConcurrentHashMap<String , CacheResponse>){
        log("Clearing Cache")
        cache.clear()
        log("Cache cleared ✅")
    }
    fun handleCacheMiss(requestMethod: HttpMethod , call : ApplicationCall , cache : ConcurrentHashMap<String , CacheResponse> , cacheKey : String ,path : String , startTime : Long) {
        runBlocking {


            val proxiedResponse = client.request("$url$path",) {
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
            //creating a instance of CacheResponse
            val cr = CacheResponse()
            cr.response = responseBody
            cr.TTL = System.currentTimeMillis()
            // add proxy info header
            call.response.headers.append("X-Proxied-From", url)
            //  ✅ 2. Store in cache
            cache[cacheKey] = cr
            log("📦 CACHE STORE: $cacheKey")
            miss++;
            call.response.headers.append("X-Cache", "Miss")

            call.respondText(
                responseBody,
                contentType = proxiedResponse.contentType() ?: ContentType.Application.Json,
                status = proxiedResponse.status
            )
            val duration = System.currentTimeMillis() - startTime
            log(
                "✅ PROXIED: ${requestMethod.value} $path -> ${proxiedResponse.status} (${duration}ms) ${
                    call.response.headers.values(
                        "X-Cache"
                    )
                }"
            )
        }
    }
    private fun log(message: String) {
        println("[${LocalDateTime.now()}] SERVER-$port: $message")
    }
    private fun  generateCacheKey(method : HttpMethod , path : String) : String{
        return "${method.value}$path"
    }
}
