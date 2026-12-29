package me.lesh.chatter.util

import android.content.Context
import android.text.format.DateUtils
import java.time.ZoneId
import java.util.Formatter

/** "Tuesday, January 5" for epoch milliseconds, without the year. */
fun longDay(context: Context, at: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    DateUtils.formatDateRange(context, Formatter(), at, at, FORMAT, zone.id).toString()

private const val FORMAT = DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR
