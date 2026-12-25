package com.batteryhealth.ui

import java.text.DateFormat
import java.util.Date

fun formatDateTime(ms: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))
