package org.cache.proxy

import picocli.CommandLine

fun main(args: Array<String>) {
    CommandLine(ProxyServer()).execute(*args)
}
