package com.aicode.feature.schedule.selfdev

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 定时任务计划解析（自研）：支持一次性（in / at / tomorrow）与标准 5 字段 cron。
 *
 * 不依赖第三方 cron 库；解析失败返回 null，由调用方给出可读错误。
 */
object SelfDevScheduleParser {

    private val CRON_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val AT_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** 是否为一次性计划（执行后不再计算下一次）。 */
    fun isOneShot(expression: String): Boolean {
        val text = normalize(expression).lowercase()
        return text.startsWith("in ") ||
            text.startsWith("at ") ||
            text.startsWith("tomorrow ") ||
            text.startsWith("today ")
    }

    /**
     * 把常见中文自然语言计划归一化为 cron / in / at / tomorrow 语法，
     * 例如「每天 08:00」「每周一 09:30」「每 30 分钟」「30 分钟后」。
     */
    fun normalize(expression: String): String {
        val trimmed = expression.trim()
        // 界面提示与用户习惯会写成「cron 0 8 * * *」，解析前去掉这个可选前缀。
        val raw = if (trimmed.startsWith("cron ", ignoreCase = true)) trimmed.substring(5).trim() else trimmed
        if (raw.isEmpty()) return raw
        val compact = raw.replace(Regex("\\s+"), "")
        val relative = Regex("^(\\d+)(分钟|小时|天)后$").matchEntire(compact)
        if (relative != null) {
            val n = relative.groupValues[1]
            val unit = when (relative.groupValues[2]) {
                "分钟" -> "m"
                "小时" -> "h"
                else -> "d"
            }
            return "in $n$unit"
        }
        if (compact == "每小时") return "0 * * * *"
        Regex("^每(\\d+)分钟$").matchEntire(compact)?.let { m ->
            return "*/${m.groupValues[1]} * * * *"
        }
        Regex("^每(\\d+)小时$").matchEntire(compact)?.let { m ->
            return "0 */${m.groupValues[1]} * * *"
        }
        Regex("^(?:每天|每日)(.+)$").matchEntire(compact)?.let { m ->
            val hm = parseTime(m.groupValues[1]) ?: return@let
            return "${hm.second} ${hm.first} * * *"
        }
        Regex("^工作日(.+)$").matchEntire(compact)?.let { m ->
            val hm = parseTime(m.groupValues[1]) ?: return@let
            return "${hm.second} ${hm.first} * * 1-5"
        }
        Regex("^每周([一二三四五六日天])(.+)$").matchEntire(compact)?.let { m ->
            val dow = when (m.groupValues[1]) {
                "一" -> 1
                "二" -> 2
                "三" -> 3
                "四" -> 4
                "五" -> 5
                "六" -> 6
                else -> 0
            }
            val hm = parseTime(m.groupValues[2]) ?: return@let
            return "${hm.second} ${hm.first} * * $dow"
        }
        Regex("^每月(\\d{1,2})(?:日|号)?(.+)$").matchEntire(compact)?.let { m ->
            val day = m.groupValues[1].toIntOrNull()?.takeIf { it in 1..31 } ?: return@let
            val hm = parseTime(m.groupValues[2]) ?: return@let
            return "${hm.second} ${hm.first} $day * *"
        }
        if (compact.startsWith("明天")) return "tomorrow ${compact.removePrefix("明天")}"
        if (compact.startsWith("今天")) return "today ${compact.removePrefix("今天")}"
        return raw
    }

    /** 解析 HH:mm 或 H:mm，返回 Pair(时, 分)。 */
    private fun parseTime(text: String): Pair<Int, Int>? {
        val m = Regex("^(\\d{1,2})[:：](\\d{2})$").matchEntire(text.trim()) ?: return null
        val hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    /**
     * 计算 [now] 之后的下一次触发时间；无法解析或已过期返回 null。
     */
    fun nextRunAt(expression: String, now: Long = System.currentTimeMillis()): Long? {
        val text = normalize(expression)
        if (text.isEmpty()) return null
        return when {
            text.lowercase().startsWith("in ") -> parseRelative(text, now)
            text.lowercase().startsWith("at ") -> parseAbsolute(text, now)
            text.lowercase().startsWith("tomorrow ") || text.lowercase().startsWith("today ") ->
                parseDayRelative(text, now)
            else -> parseCronNext(text, now)
        }
    }

    /** 校验表达式；null 表示合法（且存在下一次触发）。 */
    fun validate(expression: String, now: Long = System.currentTimeMillis()): String? {
        val text = expression.trim()
        if (text.isEmpty()) return "请输入计划表达式"
        val normalized = normalize(text)
        val next = nextRunAt(normalized, now) ?: return "无法解析或已过期：$text"
        if (next <= now) return "计划时间必须晚于当前时间"
        return null
    }

    fun describe(expression: String): String {
        val text = normalize(expression)
        return when {
            text.lowercase().startsWith("in ") -> "一次性 · ${text.removePrefix("in ").removePrefix("IN ").trim()} 后"
            text.lowercase().startsWith("at ") -> "一次性 · $text"
            text.lowercase().startsWith("tomorrow ") -> "一次性 · 明天 ${text.substringAfter(' ').trim()}"
            text.lowercase().startsWith("today ") -> "一次性 · 今天 ${text.substringAfter(' ').trim()}"
            else -> "Cron · $text"
        }
    }

    private fun parseRelative(text: String, now: Long): Long? {
        val raw = text.substringAfter(' ').trim().lowercase()
        val match = Regex("^(\\d+)\\s*(m|min|h|d)$").matchEntire(raw) ?: return null
        val n = match.groupValues[1].toLongOrNull() ?: return null
        if (n <= 0) return null
        val unit = match.groupValues[2]
        val millis = when (unit) {
            "m", "min" -> n * 60_000L
            "h" -> n * 3_600_000L
            "d" -> n * 86_400_000L
            else -> return null
        }
        return now + millis
    }

    private fun parseAbsolute(text: String, now: Long): Long? {
        val raw = text.substringAfter(' ').trim()
        val parsed = runCatching { LocalDateTime.parse(raw, AT_FORMAT) }.getOrNull() ?: return null
        val zone = ZoneId.systemDefault()
        val millis = parsed.atZone(zone).toInstant().toEpochMilli()
        return millis.takeIf { it > now }
    }

    private fun parseDayRelative(text: String, now: Long): Long? {
        val lower = text.lowercase()
        val dayOffset = if (lower.startsWith("tomorrow ")) 1L else 0L
        val timeRaw = text.substringAfter(' ').trim()
        val time = runCatching { LocalTime.parse(timeRaw) }.getOrNull()
            ?: runCatching {
                val m = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(timeRaw)
                if (m != null) LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()) else null
            }.getOrNull()
            ?: return null
        val zone = ZoneId.systemDefault()
        var date = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(dayOffset)
        var millis = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
        if (millis <= now && dayOffset == 0L) {
            date = date.plusDays(1)
            millis = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
        }
        return millis.takeIf { it > now }
    }

    // ─── 5 字段 cron ───────────────────────────────────────────────

    private data class CronField(val values: Set<Int>, val wildcard: Boolean)

    private data class CronSpec(
        val minute: CronField,
        val hour: CronField,
        val dayOfMonth: CronField,
        val month: CronField,
        val dayOfWeek: CronField
    )

    private fun parseCronNext(expression: String, now: Long): Long? {
        val spec = parseCron(expression) ?: return null
        val zone = ZoneId.systemDefault()
        val start = java.time.Instant.ofEpochMilli(now).atZone(zone)
        var date = start.toLocalDate()
        val lastDate = date.plusDays(366 * 5)
        val minutes = spec.minute.values.sorted()
        val hours = spec.hour.values.sorted()
        while (!date.isAfter(lastDate)) {
            if (dateMatches(spec, date)) {
                for (hour in hours) {
                    for (minute in minutes) {
                        val millis = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
                        if (millis > now) return millis
                    }
                }
            }
            date = date.plusDays(1)
        }
        return null
    }

    private fun dateMatches(spec: CronSpec, date: LocalDate): Boolean {
        val month = date.monthValue
        if (month !in spec.month.values) return false
        val dom = date.dayOfMonth
        val cronDow = date.dayOfWeek.value % 7 // Mon=1..Sun=7 -> Sun=0, Mon=1
        val domMatch = dom in spec.dayOfMonth.values
        val dowMatch = cronDow in spec.dayOfWeek.values
        return when {
            spec.dayOfMonth.wildcard && spec.dayOfWeek.wildcard -> true
            spec.dayOfMonth.wildcard -> dowMatch
            spec.dayOfWeek.wildcard -> domMatch
            else -> domMatch || dowMatch
        }
    }

    private fun parseCron(expression: String): CronSpec? {
        val fields = expression.trim().split(Regex("\\s+"))
        if (fields.size != 5) return null
        val minute = parseField(fields[0], 0, 59) ?: return null
        val hour = parseField(fields[1], 0, 23) ?: return null
        val dayOfMonth = parseField(fields[2], 1, 31) ?: return null
        val month = parseField(fields[3], 1, 12) ?: return null
        val dayOfWeek = parseField(fields[4], 0, 7)?.let { raw ->
            // 7 与 0 都表示周日
            val normalized = raw.values.map { if (it == 7) 0 else it }.toSet()
            raw.copy(values = normalized)
        } ?: return null
        return CronSpec(minute, hour, dayOfMonth, month, dayOfWeek)
    }

    private fun parseField(field: String, min: Int, max: Int): CronField? {
        val wildcard = field == "*"
        val values = sortedSetOf<Int>()
        for (part in field.split(',')) {
            if (part.isEmpty()) return null
            val stepText = part.substringAfter('/', "")
            val rangeText = part.substringBefore('/')
            val step = if (stepText.isEmpty()) 1 else stepText.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val range = when {
                rangeText == "*" -> min..max
                rangeText.contains('-') -> {
                    val bounds = rangeText.split('-')
                    if (bounds.size != 2) return null
                    val from = bounds[0].toIntOrNull() ?: return null
                    val to = bounds[1].toIntOrNull() ?: return null
                    if (from < min || to > max || from > to) return null
                    from..to
                }
                else -> {
                    val single = rangeText.toIntOrNull() ?: return null
                    if (single < min || single > max) return null
                    single..single
                }
            }
            var value = range.first
            while (value <= range.last) {
                values += value
                value += step
            }
        }
        if (values.isEmpty()) return null
        return CronField(values, wildcard)
    }
}
