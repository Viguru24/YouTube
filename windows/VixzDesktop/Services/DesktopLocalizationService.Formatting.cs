using System;
using System.Text.RegularExpressions;

namespace VixzDesktop.Services
{
    public static partial class DesktopLocalizationService
    {
        public static string LocalizeRelativeTime(string? raw, string? langCode = null)
        {
            if (string.IsNullOrWhiteSpace(raw)) return "";
            var lang = (langCode ?? CurrentLanguageCode).ToUpperInvariant();
            if (lang == "EN") return raw;

            var lower = raw.Trim().ToLowerInvariant();
            bool isStreamed = lower.Contains("streamed") || lower.Contains("en vivo") || lower.Contains("direct");

            if (lower.Contains("just now") || lower.Contains("moments ago") || lower.Contains("now"))
            {
                return lang switch
                {
                    "ES" => "hace un momento",
                    "FR" => "à l'instant",
                    "DE" => "gerade eben",
                    "PT" => "agora mesmo",
                    "IT" => "proprio ora",
                    "RU" => "только что",
                    "JA" => "たった今",
                    "KO" => "방금 전",
                    "ZH" => "刚刚",
                    "HI" => "अभी-अभी",
                    "AR" => "الآن",
                    _ => raw
                };
            }

            if (lower.Contains("yesterday"))
            {
                return lang switch
                {
                    "ES" => "ayer",
                    "FR" => "hier",
                    "DE" => "gestern",
                    "PT" => "ontem",
                    "IT" => "ieri",
                    "RU" => "вчера",
                    "JA" => "昨日",
                    "KO" => "어제",
                    "ZH" => "昨天",
                    "HI" => "कल",
                    "AR" => "أمس",
                    _ => raw
                };
            }

            if (lower.Contains("today"))
            {
                return lang switch
                {
                    "ES" => "hoy",
                    "FR" => "aujourd'hui",
                    "DE" => "heute",
                    "PT" => "hoje",
                    "IT" => "oggi",
                    "RU" => "сегодня",
                    "JA" => "今日",
                    "KO" => "오늘",
                    "ZH" => "今天",
                    "HI" => "आज",
                    "AR" => "اليوم",
                    _ => raw
                };
            }

            var match = Regex.Match(lower, @"(\d+)\s*(second|sec|minute|min|hour|hr|day|week|month|year)s?\s*ago", RegexOptions.IgnoreCase);
            if (!match.Success)
            {
                match = Regex.Match(lower, @"(\d+)\s*(second|minute|hour|day|week|month|year)s?", RegexOptions.IgnoreCase);
            }

            if (match.Success)
            {
                if (long.TryParse(match.Groups[1].Value, out long num))
                {
                    var unit = match.Groups[2].Value.ToLowerInvariant();
                    string result = FormatRelativeUnit(num, unit, lang);
                    if (isStreamed)
                    {
                        string streamPrefix = lang switch
                        {
                            "ES" => "Emitido ",
                            "FR" => "Diffusé ",
                            "DE" => "Gestreamt ",
                            "PT" => "Transmitido ",
                            "IT" => "Trasmesso ",
                            "RU" => "Транслировалось ",
                            "JA" => "配信済み ",
                            "KO" => "스트리밍 완료: ",
                            "ZH" => "已直播 ",
                            "HI" => "लाइव स्ट्रीम ",
                            "AR" => "تم البث ",
                            _ => "Streamed "
                        };
                        return streamPrefix + result;
                    }
                    return result;
                }
            }

            return raw;
        }

        private static string FormatRelativeUnit(long num, string unit, string lang)
        {
            bool isSec = unit.StartsWith("sec");
            bool isMin = unit.StartsWith("min");
            bool isHour = unit.StartsWith("hour") || unit.StartsWith("hr");
            bool isDay = unit.StartsWith("day");
            bool isWeek = unit.StartsWith("week");
            bool isMonth = unit.StartsWith("month");
            bool isYear = unit.StartsWith("year");

            return lang switch
            {
                "ES" => isSec ? $"hace {num} segundo{(num != 1 ? "s" : "")}"
                      : isMin ? $"hace {num} minuto{(num != 1 ? "s" : "")}"
                      : isHour ? $"hace {num} hora{(num != 1 ? "s" : "")}"
                      : isDay ? (num == 1 ? "hace 1 día" : $"hace {num} días")
                      : isWeek ? $"hace {num} semana{(num != 1 ? "s" : "")}"
                      : isMonth ? (num == 1 ? "hace 1 mes" : $"hace {num} meses")
                      : isYear ? (num == 1 ? "hace 1 año" : $"hace {num} años")
                      : $"hace {num} {unit}",

                "FR" => isSec ? $"il y a {num} seconde{(num > 1 ? "s" : "")}"
                      : isMin ? $"il y a {num} minute{(num > 1 ? "s" : "")}"
                      : isHour ? $"il y a {num} heure{(num > 1 ? "s" : "")}"
                      : isDay ? $"il y a {num} jour{(num > 1 ? "s" : "")}"
                      : isWeek ? $"il y a {num} semaine{(num > 1 ? "s" : "")}"
                      : isMonth ? $"il y a {num} mois"
                      : isYear ? $"il y a {num} an{(num > 1 ? "s" : "")}"
                      : $"il y a {num} {unit}",

                "DE" => isSec ? $"vor {num} Sekunde{(num != 1 ? "n" : "")}"
                      : isMin ? $"vor {num} Minute{(num != 1 ? "n" : "")}"
                      : isHour ? $"vor {num} Stunde{(num != 1 ? "n" : "")}"
                      : isDay ? (num == 1 ? "vor 1 Tag" : $"vor {num} Tagen")
                      : isWeek ? $"vor {num} Woche{(num != 1 ? "n" : "")}"
                      : isMonth ? (num == 1 ? "vor 1 Monat" : $"vor {num} Monaten")
                      : isYear ? (num == 1 ? "vor 1 Jahr" : $"vor {num} Jahren")
                      : $"vor {num} {unit}",

                "PT" => isSec ? $"há {num} segundo{(num != 1 ? "s" : "")}"
                      : isMin ? $"há {num} minuto{(num != 1 ? "s" : "")}"
                      : isHour ? $"há {num} hora{(num != 1 ? "s" : "")}"
                      : isDay ? (num == 1 ? "há 1 dia" : $"há {num} dias")
                      : isWeek ? $"há {num} semana{(num != 1 ? "s" : "")}"
                      : isMonth ? (num == 1 ? "há 1 mês" : $"há {num} meses")
                      : isYear ? (num == 1 ? "há 1 ano" : $"há {num} anos")
                      : $"há {num} {unit}",

                "IT" => isSec ? $"{num} second{(num == 1 ? "o" : "i")} fa"
                      : isMin ? $"{num} minut{(num == 1 ? "o" : "i")} fa"
                      : isHour ? $"{num} or{(num == 1 ? "a" : "e")} fa"
                      : isDay ? $"{num} giorn{(num == 1 ? "o" : "i")} fa"
                      : isWeek ? $"{num} settiman{(num == 1 ? "a" : "e")} fa"
                      : isMonth ? $"{num} mes{(num == 1 ? "e" : "i")} fa"
                      : isYear ? $"{num} ann{(num == 1 ? "o" : "i")} fa"
                      : $"{num} {unit} fa",

                "RU" => isSec ? $"{num} сек. назад"
                      : isMin ? $"{num} мин. назад"
                      : isHour ? (num % 10 == 1 && num % 100 != 11 ? $"{num} час назад" : num % 10 >= 2 && num % 10 <= 4 && (num % 100 < 10 || num % 100 >= 20) ? $"{num} часа назад" : $"{num} часов назад")
                      : isDay ? (num % 10 == 1 && num % 100 != 11 ? $"{num} день назад" : num % 10 >= 2 && num % 10 <= 4 && (num % 100 < 10 || num % 100 >= 20) ? $"{num} дня назад" : $"{num} дней назад")
                      : isWeek ? (num % 10 == 1 && num % 100 != 11 ? $"{num} неделю назад" : num % 10 >= 2 && num % 10 <= 4 && (num % 100 < 10 || num % 100 >= 20) ? $"{num} недели назад" : $"{num} недель назад")
                      : isMonth ? (num % 10 == 1 && num % 100 != 11 ? $"{num} месяц назад" : num % 10 >= 2 && num % 10 <= 4 && (num % 100 < 10 || num % 100 >= 20) ? $"{num} месяца назад" : $"{num} месяцев назад")
                      : isYear ? (num % 10 == 1 && num % 100 != 11 ? $"{num} год назад" : num % 10 >= 2 && num % 10 <= 4 && (num % 100 < 10 || num % 100 >= 20) ? $"{num} года назад" : $"{num} лет назад")
                      : $"{num} назад",

                "JA" => isSec ? $"{num}秒前"
                      : isMin ? $"{num}分前"
                      : isHour ? $"{num}時間前"
                      : isDay ? $"{num}日前"
                      : isWeek ? $"{num}週間前"
                      : isMonth ? $"{num}か月前"
                      : isYear ? $"{num}年前"
                      : $"{num}前",

                "KO" => isSec ? $"{num}초 전"
                      : isMin ? $"{num}분 전"
                      : isHour ? $"{num}시간 전"
                      : isDay ? $"{num}일 전"
                      : isWeek ? $"{num}주 전"
                      : isMonth ? $"{num}개월 전"
                      : isYear ? $"{num}년 전"
                      : $"{num} 전",

                "ZH" => isSec ? $"{num} 秒前"
                      : isMin ? $"{num} 分钟前"
                      : isHour ? $"{num} 小时前"
                      : isDay ? $"{num} 天前"
                      : isWeek ? $"{num} 周前"
                      : isMonth ? $"{num} 个月前"
                      : isYear ? $"{num} 年前"
                      : $"{num} 前",

                "HI" => isSec ? $"{num} सेकंड पहले"
                      : isMin ? $"{num} मिनट पहले"
                      : isHour ? $"{num} घंटे पहले"
                      : isDay ? $"{num} दिन पहले"
                      : isWeek ? $"{num} सप्ताह पहले"
                      : isMonth ? $"{num} महीने पहले"
                      : isYear ? $"{num} साल पहले"
                      : $"{num} पहले",

                "AR" => isSec ? (num == 1 ? "منذ ثانية" : num == 2 ? "منذ ثانيتين" : num <= 10 ? $"منذ {num} ثوانٍ" : $"منذ {num} ثانية")
                      : isMin ? (num == 1 ? "منذ دقيقة" : num == 2 ? "منذ دقيقتين" : num <= 10 ? $"منذ {num} دقائق" : $"منذ {num} دقيقة")
                      : isHour ? (num == 1 ? "منذ ساعة" : num == 2 ? "منذ ساعتين" : num <= 10 ? $"منذ {num} ساعات" : $"منذ {num} ساعة")
                      : isDay ? (num == 1 ? "منذ يوم" : num == 2 ? "منذ يومين" : num <= 10 ? $"منذ {num} أيام" : $"منذ {num} يوم")
                      : isWeek ? (num == 1 ? "منذ أسبوع" : num == 2 ? "منذ أسبوعين" : num <= 10 ? $"منذ {num} أسابيع" : $"منذ {num} أسبوع")
                      : isMonth ? (num == 1 ? "منذ شهر" : num == 2 ? "منذ شهرين" : num <= 10 ? $"منذ {num} أشهر" : $"منذ {num} شهر")
                      : isYear ? (num == 1 ? "منذ سنة" : num == 2 ? "منذ سنتين" : num <= 10 ? $"منذ {num} سنوات" : $"منذ {num} سنة")
                      : $"منذ {num} {unit}",

                _ => $"{num} {unit} ago"
            };
        }

        public static string LocalizeViewCount(string? raw, string? langCode = null)
        {
            if (string.IsNullOrWhiteSpace(raw)) return "";
            var lang = (langCode ?? CurrentLanguageCode).ToUpperInvariant();
            if (lang == "EN") return raw;

            var lower = raw.Trim().ToLowerInvariant();

            if (lower.Contains("no views"))
            {
                return lang switch
                {
                    "ES" => "Sin vistas",
                    "FR" => "Aucune vue",
                    "DE" => "Keine Aufrufe",
                    "PT" => "Nenhuma visualização",
                    "IT" => "Nessuna visualizzazione",
                    "RU" => "Нет просмотров",
                    "JA" => "視聴回数なし",
                    "KO" => "조회수 없음",
                    "ZH" => "暂无观看",
                    "HI" => "कोई दृश्य नहीं",
                    "AR" => "بلا مشاهدات",
                    _ => raw
                };
            }

            var match = Regex.Match(lower, @"^([\d\.,]+(?:\s*[kmbt])?)\s*(?:views|view)?", RegexOptions.IgnoreCase);
            if (match.Success)
            {
                string countPart = match.Groups[1].Value.Trim().ToUpperInvariant();
                
                return lang switch
                {
                    "ES" => $"{countPart} visualizaciones",
                    "FR" => $"{countPart} vues",
                    "DE" => $"{countPart} Aufrufe",
                    "PT" => $"{countPart} visualizações",
                    "IT" => $"{countPart} visualizzazioni",
                    "RU" => $"{countPart} просмотров",
                    "JA" => $"{countPart} 回視聴",
                    "KO" => $"{countPart}회 조회",
                    "ZH" => $"{countPart} 次观看",
                    "HI" => $"{countPart} दृश्य",
                    "AR" => $"{countPart} مشاهدة",
                    _ => $"{countPart} views"
                };
            }

            return raw;
        }
    }
}
