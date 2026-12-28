package me.lesh.chatter.util

import android.content.Context
import android.text.format.DateUtils

/** "Tuesday, January 5" for epoch milliseconds, without the year. */
fun longDay(context: Context, at: Long): String =
    DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR)
