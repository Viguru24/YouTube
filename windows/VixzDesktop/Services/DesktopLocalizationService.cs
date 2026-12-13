using System;
using System.Collections.Generic;

namespace VixzDesktop.Services
{
    public static partial class DesktopLocalizationService
    {
        public static string CurrentLanguageCode { get; set; } = "EN";

        public static readonly Dictionary<string, (string DisplayName, string Flag, string NativeName)> AvailableLanguages =
            new Dictionary<string, (string, string, string)>(StringComparer.OrdinalIgnoreCase)
        {
            { "EN", ("English", "🇺🇸", "English") },
            { "ES", ("Español", "🇪🇸", "Español") },
            { "FR", ("Français", "🇫🇷", "Français") },
            { "DE", ("Deutsch", "🇩🇪", "Deutsch") },
            { "PT", ("Português", "🇧🇷", "Português") },
            { "IT", ("Italiano", "🇮🇹", "Italiano") },
            { "RU", ("Русский", "🇷🇺", "Русский") },
            { "JA", ("日本語", "🇯🇵", "日本語") },
            { "KO", ("한국어", "🇰🇷", "한국어") },
            { "ZH", ("简体中文", "🇨🇳", "简体中文") },
            { "HI", ("हिन्दी", "🇮🇳", "हिन्दी") },
            { "AR", ("العربية", "🇸🇦", "العربية") }
        };

        private static readonly Dictionary<string, DesktopStrings> Translations =
            new Dictionary<string, DesktopStrings>(StringComparer.OrdinalIgnoreCase)
        {
            { "EN", new DesktopStrings() },
            { "ES", DesktopLocalizationData.Es },
            { "FR", DesktopLocalizationData.Fr },
            { "DE", DesktopLocalizationData.De },
            { "PT", DesktopLocalizationData.Pt },
            { "IT", DesktopLocalizationData.It },
            { "RU", DesktopLocalizationData.Ru },
            { "JA", DesktopLocalizationData.Ja },
            { "KO", DesktopLocalizationData.Ko },
            { "ZH", DesktopLocalizationData.Zh },
            { "HI", DesktopLocalizationData.Hi },
            { "AR", DesktopLocalizationData.Ar }
        };

        public static DesktopStrings GetStrings(string? langCode = null)
        {
            var code = langCode ?? CurrentLanguageCode;
            if (Translations.TryGetValue(code, out var strings))
            {
                return strings;
            }
            return Translations["EN"];
        }
    }
}
