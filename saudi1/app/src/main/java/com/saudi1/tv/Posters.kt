package com.saudi1.tv

import coil.intercept.Interceptor
import coil.request.ErrorResult
import coil.request.ImageResult
import coil.size.Dimension

/** The providers' lists name TMDB's posters of 600 x 900; a poster on a shelf is drawn about 240 wide. TMDB has each picture in
 *  several sizes, so the one that is enough is asked for: about a third of the bytes, and a shelf is full sooner (as on the Samsung
 *  since 28 Dec 2026: "films and series should load faster"). When that one does not come: the list's own, as before. */
object Posters : Interceptor {
    private val PIC = Regex("/t/p/(w600_and_h900_[a-z0-9]+|w500|w780|w1280|original)/(?=[^/]+$)")
    private val SIZES = listOf(185, 342, 500, 780, 1280)
    /** the address of the smaller one; null = the list's own is right */
    fun small(u: String, px: Int): String? {
        val m = PIC.find(u) ?: return null
        val has = Regex("\\d+").find(m.groupValues[1])?.value?.toInt() ?: 4000
        val w = SIZES.firstOrNull { it >= px } ?: return null
        return if (w >= has) null else u.replaceRange(m.range, "/t/p/w$w/")
    }
    /** six smaller ones that did not come while the list's own did, and not one that came: they are not asked for again */
    @Volatile private var good = 0; @Volatile private var bad = 0
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val r = chain.request; val u = r.data as? String; val px = (chain.size.width as? Dimension.Pixels)?.px ?: 0
        val s = (if (u != null && px > 0 && (good > 0 || bad < 6)) small(u, px) else null) ?: return chain.proceed(r)
        val x = chain.proceed(r.newBuilder().data(s).build())
        if (x !is ErrorResult) { good++; return x }
        return chain.proceed(r).also { if (it !is ErrorResult) bad++ }
    }
}
