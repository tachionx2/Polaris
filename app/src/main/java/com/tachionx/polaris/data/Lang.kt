package com.tachionx.polaris.data

import java.util.Locale

/** Lingua dell'interfaccia: italiano o inglese. Uso: tr("Ciao", "Hello"). */
object Lang {
    @Volatile
    var english: Boolean = false

    val locale: Locale get() = if (english) Locale.UK else Locale.ITALY
    val valhalla: String get() = if (english) "en-US" else "it-IT"
}

fun tr(it: String, en: String): String = if (Lang.english) en else it
