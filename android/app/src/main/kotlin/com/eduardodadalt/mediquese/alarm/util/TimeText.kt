package com.eduardodadalt.mediquese.alarm.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Horário sempre em 24h (pt-BR), independente do idioma configurado no celular. */
object TimeText {
    private val LOCALE = Locale.forLanguageTag("pt-BR")

    fun format(millis: Long): String = SimpleDateFormat("HH:mm", LOCALE).format(Date(millis))
}
