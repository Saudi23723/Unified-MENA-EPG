package com.saudi1.tv

import java.io.IOException
import java.net.InetAddress
import java.net.Inet4Address

/** DNS failover for one configured provider. Never try a different provider or a different login. */
internal object CloudRoute {
    enum class Failure { DIRECTORY, DEVICE, CHANNEL, ACCESS, TRANSPORT }
    class Error(val kind: Failure, val routes: Int = 0, val confirmed: Boolean = false) : IOException(kind.name)

    fun addresses(answers: List<InetAddress>): List<InetAddress> =
        answers.filterIsInstance<Inet4Address>().distinct().take(3)

    // Ignore directional marks from copying a label in an Arabic UI. Never substitute
    // lookalike letters (e.g. O and 0), or silently try different serial numbers.
    fun serial(input: String): String {
        val s = input.filterNot { it.isWhitespace() || it.category == CharCategory.FORMAT }.map {
            when (it) {
                in '٠'..'٩' -> '0' + (it - '٠')
                in '۰'..'۹' -> '0' + (it - '۰')
                else -> it
            }
        }.joinToString("")
        require(s.matches(Regex("[a-zA-Z0-9]{8,32}"))) { "invalid serial" }
        return s.uppercase(java.util.Locale.ROOT)
    }

    /** A directory response is not proof of an online recorder. Prefer a positive
     * device response. Retain a single compatibility route for older devices whose
     * lookup service is silent. Never replay an unsuccessful login. */
    internal class Candidate<T>(val value: T, val confirmed: Boolean, val release: () -> Unit)

    fun <T> select(answers: List<InetAddress>, lookup: (InetAddress) -> Candidate<T>?): Pair<Candidate<T>, Int> {
        var fallback: Candidate<T>? = null
        var tries = 0
        var failure = Failure.TRANSPORT
        try {
            for (ip in addresses(answers)) {
                tries++
                val r = try { lookup(ip) } catch (e: Error) {
                    if (e.kind != Failure.DIRECTORY && e.kind != Failure.TRANSPORT) throw Error(e.kind, tries)
                    if (e.kind == Failure.DIRECTORY) failure = e.kind
                    continue
                } ?: continue
                if (r.confirmed) return r to tries
                if (fallback == null) fallback = r else r.release()
            }
            val last = fallback ?: throw Error(failure, tries)
            fallback = null
            return last to tries
        } finally {
            fallback?.release?.invoke()
        }
    }
}
