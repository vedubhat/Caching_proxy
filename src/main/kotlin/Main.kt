package org.cache.proxy

import picocli.CommandLine

fun main(args: Array<String>) {
    val p = ProxyServer()
    CommandLine(p).execute(*args)
}
