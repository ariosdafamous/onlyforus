package com.example.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object DateUtils {
    private val russianLocale = Locale("ru", "RU")
    private const val MILLIS_PER_DAY = 86_400_000L

    fun todayEpochDay(): Long {
        val cal = Calendar.getInstance()
        return calendarToLocalEpochDay(cal)
    }

    fun utcMillisToLocalEpochDay(utcMillis: Long): Long {
        val utc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = utcMillis
        }
        val local = Calendar.getInstance().apply {
            clear()
            set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH))
        }
        return calendarToLocalEpochDay(local)
    }

    fun localEpochDayToUtcMillis(epochDay: Long): Long {
        val local = epochDayToCalendar(epochDay)
        val utc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
        }
        return utc.timeInMillis
    }

    private fun calendarToLocalEpochDay(cal: Calendar): Long {
        val utc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
        }
        return utc.timeInMillis / MILLIS_PER_DAY
    }

    fun epochDayToCalendar(epochDay: Long): Calendar {
        val utc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = epochDay * MILLIS_PER_DAY
        }
        return Calendar.getInstance().apply {
            clear()
            set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH))
        }
    }

    fun daysTogether(startEpochDay: Long): Long {
        val diff = todayEpochDay() - startEpochDay
        return if (diff < 0) 0 else diff + 1
    }

    fun daysUntilEvent(epochDay: Long, repeatsYearly: Boolean): Long {
        val today = todayEpochDay()
        if (!repeatsYearly) {
            return epochDay - today
        }
        val todayCal = epochDayToCalendar(today)
        val eventCal = epochDayToCalendar(epochDay)
        val target = Calendar.getInstance().apply {
            clear()
            set(
                todayCal.get(Calendar.YEAR),
                eventCal.get(Calendar.MONTH),
                eventCal.get(Calendar.DAY_OF_MONTH),
            )
        }
        var targetDay = calendarToLocalEpochDay(target)
        if (targetDay < today) {
            target.add(Calendar.YEAR, 1)
            targetDay = calendarToLocalEpochDay(target)
        }
        return targetDay - today
    }

    fun daysUntilNextAnniversary(startEpochDay: Long): Long =
        daysUntilEvent(startEpochDay, repeatsYearly = true)

    fun formatEpochDay(epochDay: Long): String {
        val formatter = SimpleDateFormat("d MMMM yyyy", russianLocale)
        return formatter.format(epochDayToCalendar(epochDay).time)
    }

    fun formatShortEpochDay(epochDay: Long): String {
        val formatter = SimpleDateFormat("d MMM", russianLocale)
        return formatter.format(epochDayToCalendar(epochDay).time).replace(".", "")
    }

    fun formatDayAndMonth(epochDay: Long): String {
        val formatter = SimpleDateFormat("d MMMM", russianLocale)
        return formatter.format(epochDayToCalendar(epochDay).time)
    }

    fun formatRelativeTimestamp(timestampMillis: Long): String {
        if (timestampMillis <= 0L) return ""
        val now = System.currentTimeMillis()
        val diff = (now - timestampMillis).coerceAtLeast(0L)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
        val hours = TimeUnit.MILLISECONDS.toHours(diff)
        return when {
            minutes < 1 -> "только что"
            minutes < 60 -> "$minutes мин назад"
            hours < 24 -> SimpleDateFormat("Сегодня, HH:mm", russianLocale).format(Date(timestampMillis))
            else -> SimpleDateFormat("d MMM, HH:mm", russianLocale)
                .format(Date(timestampMillis))
                .replace(".", "")
        }
    }

    fun pluralRu(count: Long, one: String, few: String, many: String): String {
        val abs = kotlin.math.abs(count) % 100
        val last = abs % 10
        return when {
            abs in 11..19 -> many
            last == 1L -> one
            last in 2..4 -> few
            else -> many
        }
    }

    fun formatDaysCount(days: Long): String =
        "$days ${pluralRu(days, "день", "дня", "дней")}"

    fun formatCountdownLabel(daysUntil: Long): String = when {
        daysUntil == 0L -> "Сегодня!"
        daysUntil == 1L -> "Завтра"
        daysUntil > 1L -> "Через ${formatDaysCount(daysUntil)}"
        daysUntil == -1L -> "Вчера"
        else -> "${formatDaysCount(-daysUntil)} назад"
    }

    fun formatTogetherDuration(startEpochDay: Long): String {
        val todayCal = epochDayToCalendar(todayEpochDay())
        val startCal = epochDayToCalendar(startEpochDay)
        if (startCal.after(todayCal)) return "Скоро начнётся"
        var years = todayCal.get(Calendar.YEAR) - startCal.get(Calendar.YEAR)
        var months = todayCal.get(Calendar.MONTH) - startCal.get(Calendar.MONTH)
        var days = todayCal.get(Calendar.DAY_OF_MONTH) - startCal.get(Calendar.DAY_OF_MONTH)
        if (days < 0) {
            months -= 1
            val prevMonth = (todayCal.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
            days += prevMonth.getActualMaximum(Calendar.DAY_OF_MONTH)
        }
        if (months < 0) {
            years -= 1
            months += 12
        }
        val parts = mutableListOf<String>()
        if (years > 0) parts += "$years ${pluralRu(years.toLong(), "год", "года", "лет")}"
        if (months > 0) parts += "$months ${pluralRu(months.toLong(), "месяц", "месяца", "месяцев")}"
        if (parts.isEmpty() || (years == 0 && days > 0)) {
            parts += "$days ${pluralRu(days.toLong(), "день", "дня", "дней")}"
        }
        return parts.joinToString(" и ")
    }
}
