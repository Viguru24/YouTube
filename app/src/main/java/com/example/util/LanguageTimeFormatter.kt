package com.example.util

import java.util.regex.Pattern

internal object LanguageTimeFormatter {
    /**
     * Translates dynamic relative publication time (e.g. "2 years ago", "1 month ago", "3 days ago", "5 hours ago", "just now")
     * into the selected application language.
     */
    fun localizeRelativeTime(raw: String?, lang: AppLanguage): String {
        if (raw.isNullOrBlank()) return ""
        if (lang == AppLanguage.EN) return raw

        val lower = raw.trim().lowercase()
        val isStreamed = lower.contains("streamed") || lower.contains("en vivo") || lower.contains("direct")

        if (lower.contains("just now") || lower.contains("moments ago") || lower.contains("now")) {
            return when (lang) {
                AppLanguage.ES -> "hace un momento"
                AppLanguage.FR -> "à l'instant"
                AppLanguage.DE -> "gerade eben"
                AppLanguage.PT -> "agora mesmo"
                AppLanguage.IT -> "proprio ora"
                AppLanguage.RU -> "только что"
                AppLanguage.JA -> "たった今"
                AppLanguage.KO -> "방금 전"
                AppLanguage.ZH -> "刚刚"
                AppLanguage.HI -> "अभी-अभी"
                AppLanguage.AR -> "الآن"
                else -> raw
            }
        }

        if (lower.contains("yesterday")) {
            return when (lang) {
                AppLanguage.ES -> "ayer"
                AppLanguage.FR -> "hier"
                AppLanguage.DE -> "gestern"
                AppLanguage.PT -> "ontem"
                AppLanguage.IT -> "ieri"
                AppLanguage.RU -> "вчера"
                AppLanguage.JA -> "昨日"
                AppLanguage.KO -> "어제"
                AppLanguage.ZH -> "昨天"
                AppLanguage.HI -> "कल"
                AppLanguage.AR -> "أمس"
                else -> raw
            }
        }

        if (lower.contains("today")) {
            return when (lang) {
                AppLanguage.ES -> "hoy"
                AppLanguage.FR -> "aujourd'hui"
                AppLanguage.DE -> "heute"
                AppLanguage.PT -> "hoje"
                AppLanguage.IT -> "oggi"
                AppLanguage.RU -> "сегодня"
                AppLanguage.JA -> "今日"
                AppLanguage.KO -> "오늘"
                AppLanguage.ZH -> "今天"
                AppLanguage.HI -> "आज"
                AppLanguage.AR -> "اليوم"
                else -> raw
            }
        }

        val pattern = Pattern.compile("""(\d+)\s*(second|sec|minute|min|hour|hr|day|week|month|year)s?\s*ago""", Pattern.CASE_INSENSITIVE)
        val matcher = pattern.matcher(lower)

        if (matcher.find()) {
            val num = matcher.group(1)?.toLongOrNull() ?: 1L
            val unit = matcher.group(2)?.lowercase() ?: "day"
            val result = formatRelativeUnit(num, unit, lang)
            return if (isStreamed) {
                val prefix = when (lang) {
                    AppLanguage.ES -> "Emitido "
                    AppLanguage.FR -> "Diffusé "
                    AppLanguage.DE -> "Gestreamt "
                    AppLanguage.PT -> "Transmitido "
                    AppLanguage.IT -> "Trasmesso "
                    AppLanguage.RU -> "Транслировалось "
                    AppLanguage.JA -> "配信済み "
                    AppLanguage.KO -> "스트리밍 완료: "
                    AppLanguage.ZH -> "已直播 "
                    AppLanguage.HI -> "लाइव स्ट्रीम "
                    AppLanguage.AR -> "تم البث "
                    else -> "Streamed "
                }
                prefix + result
            } else {
                result
            }
        }

        return raw
    }

    private fun formatRelativeUnit(num: Long, unit: String, lang: AppLanguage): String {
        val isSec = unit.startsWith("sec")
        val isMin = unit.startsWith("min")
        val isHour = unit.startsWith("hour") || unit.startsWith("hr")
        val isDay = unit.startsWith("day")
        val isWeek = unit.startsWith("week")
        val isMonth = unit.startsWith("month")
        val isYear = unit.startsWith("year")

        return when (lang) {
            AppLanguage.ES -> when {
                isSec -> "hace $num segundo${if (num != 1L) "s" else ""}"
                isMin -> "hace $num minuto${if (num != 1L) "s" else ""}"
                isHour -> "hace $num hora${if (num != 1L) "s" else ""}"
                isDay -> if (num == 1L) "hace 1 día" else "hace $num días"
                isWeek -> "hace $num semana${if (num != 1L) "s" else ""}"
                isMonth -> if (num == 1L) "hace 1 mes" else "hace $num meses"
                isYear -> if (num == 1L) "hace 1 año" else "hace $num años"
                else -> "hace $num $unit"
            }
            AppLanguage.FR -> when {
                isSec -> "il y a $num seconde${if (num > 1L) "s" else ""}"
                isMin -> "il y a $num minute${if (num > 1L) "s" else ""}"
                isHour -> "il y a $num heure${if (num > 1L) "s" else ""}"
                isDay -> "il y a $num jour${if (num > 1L) "s" else ""}"
                isWeek -> "il y a $num semaine${if (num > 1L) "s" else ""}"
                isMonth -> "il y a $num mois"
                isYear -> "il y a $num an${if (num > 1L) "s" else ""}"
                else -> "il y a $num $unit"
            }
            AppLanguage.DE -> when {
                isSec -> "vor $num Sekunde${if (num != 1L) "n" else ""}"
                isMin -> "vor $num Minute${if (num != 1L) "n" else ""}"
                isHour -> "vor $num Stunde${if (num != 1L) "n" else ""}"
                isDay -> if (num == 1L) "vor 1 Tag" else "vor $num Tagen"
                isWeek -> "vor $num Woche${if (num != 1L) "n" else ""}"
                isMonth -> if (num == 1L) "vor 1 Monat" else "vor $num Monaten"
                isYear -> if (num == 1L) "vor 1 Jahr" else "vor $num Jahren"
                else -> "vor $num $unit"
            }
            AppLanguage.PT -> when {
                isSec -> "há $num segundo${if (num != 1L) "s" else ""}"
                isMin -> "há $num minuto${if (num != 1L) "s" else ""}"
                isHour -> "há $num hora${if (num != 1L) "s" else ""}"
                isDay -> if (num == 1L) "há 1 dia" else "há $num dias"
                isWeek -> "há $num semana${if (num != 1L) "s" else ""}"
                isMonth -> if (num == 1L) "há 1 mês" else "há $num meses"
                isYear -> if (num == 1L) "há 1 ano" else "há $num anos"
                else -> "há $num $unit"
            }
            AppLanguage.IT -> when {
                isSec -> "$num second${if (num == 1L) "o" else "i"} fa"
                isMin -> "$num minut${if (num == 1L) "o" else "i"} fa"
                isHour -> "$num or${if (num == 1L) "a" else "e"} fa"
                isDay -> "$num giorn${if (num == 1L) "o" else "i"} fa"
                isWeek -> "$num settiman${if (num == 1L) "a" else "e"} fa"
                isMonth -> "$num mes${if (num == 1L) "e" else "i"} fa"
                isYear -> "$num ann${if (num == 1L) "o" else "i"} fa"
                else -> "$num $unit fa"
            }
            AppLanguage.RU -> when {
                isSec -> "$num сек. назад"
                isMin -> "$num мин. назад"
                isHour -> "$num ч. назад"
                isDay -> if (num == 1L) "1 день назад" else "$num дн. назад"
                isWeek -> "$num нед. назад"
                isMonth -> "$num мес. назад"
                isYear -> if (num == 1L) "1 год назад" else "$num г. назад"
                else -> "$num назад"
            }
            AppLanguage.JA -> when {
                isSec -> "${num}秒前"
                isMin -> "${num}分前"
                isHour -> "${num}時間前"
                isDay -> "${num}日前"
                isWeek -> "${num}週間前"
                isMonth -> "${num}か月前"
                isYear -> "${num}年前"
                else -> "${num}前"
            }
            AppLanguage.KO -> when {
                isSec -> "${num}초 전"
                isMin -> "${num}분 전"
                isHour -> "${num}시간 전"
                isDay -> "${num}일 전"
                isWeek -> "${num}주 전"
                isMonth -> "${num}개월 전"
                isYear -> "${num}년 전"
                else -> "${num} 전"
            }
            AppLanguage.ZH -> when {
                isSec -> "$num 秒前"
                isMin -> "$num 分钟前"
                isHour -> "$num 小时前"
                isDay -> "$num 天前"
                isWeek -> "$num 周前"
                isMonth -> "$num 个月前"
                isYear -> "$num 年前"
                else -> "$num 前"
            }
            AppLanguage.HI -> when {
                isSec -> "$num सेकंड पहले"
                isMin -> "$num मिनट पहले"
                isHour -> "$num घंटे पहले"
                isDay -> "$num दिन पहले"
                isWeek -> "$num सप्ताह पहले"
                isMonth -> "$num महीने पहले"
                isYear -> "$num साल पहले"
                else -> "$num पहले"
            }
            AppLanguage.AR -> when {
                isSec -> if (num == 1L) "منذ ثانية" else "منذ $num ثانية"
                isMin -> if (num == 1L) "منذ دقيقة" else "منذ $num دقيقة"
                isHour -> if (num == 1L) "منذ ساعة" else "منذ $num ساعة"
                isDay -> if (num == 1L) "منذ يوم" else if (num == 2L) "منذ يومين" else "منذ $num أيام"
                isWeek -> if (num == 1L) "منذ أسبوع" else "منذ $num أسابيع"
                isMonth -> if (num == 1L) "منذ شهر" else "منذ $num أشهر"
                isYear -> if (num == 1L) "منذ سنة" else "منذ $num سنوات"
                else -> "منذ $num $unit"
            }
            else -> "$num $unit ago"
        }
    }

    /**
     * Translates view count strings (e.g. "1.2M views", "500K views", "1,234 views", "No views")
     * into the selected application language.
     */
    fun localizeViewCount(raw: String?, lang: AppLanguage): String {
        if (raw.isNullOrBlank()) return ""
        if (lang == AppLanguage.EN) return raw

        val lower = raw.trim().lowercase()

        if (lower.contains("no views")) {
            return when (lang) {
                AppLanguage.ES -> "Sin vistas"
                AppLanguage.FR -> "Aucune vue"
                AppLanguage.DE -> "Keine Aufrufe"
                AppLanguage.PT -> "Nenhuma visualização"
                AppLanguage.IT -> "Nessuna visualizzazione"
                AppLanguage.RU -> "Нет просмотров"
                AppLanguage.JA -> "視聴回数なし"
                AppLanguage.KO -> "조회수 없음"
                AppLanguage.ZH -> "暂无观看"
                AppLanguage.HI -> "कोई दृश्य नहीं"
                AppLanguage.AR -> "بلا مشاهدات"
                else -> raw
            }
        }

        val pattern = Pattern.compile("""^([\d\.,]+(?:\s*[kmbt])?)\s*(?:views|view)?""", Pattern.CASE_INSENSITIVE)
        val matcher = pattern.matcher(lower)
        if (matcher.find()) {
            val countPart = matcher.group(1)?.trim()?.uppercase() ?: ""
            return when (lang) {
                AppLanguage.ES -> "$countPart visualizaciones"
                AppLanguage.FR -> "$countPart vues"
                AppLanguage.DE -> "$countPart Aufrufe"
                AppLanguage.PT -> "$countPart visualizações"
                AppLanguage.IT -> "$countPart visualizzazioni"
                AppLanguage.RU -> "$countPart просмотров"
                AppLanguage.JA -> "${countPart}回視聴"
                AppLanguage.KO -> "${countPart}회 조회"
                AppLanguage.ZH -> "$countPart 次观看"
                AppLanguage.HI -> "$countPart दृश्य"
                AppLanguage.AR -> "$countPart مشاهدة"
                else -> "$countPart views"
            }
        }

        return raw
    }
}
