namespace VixzDesktop.Services
{
    internal static partial class PlayerHostTemplate
    {
        public static string BuildPlayerHtml() => HeadAndCore + PlayerScriptsPart;
    }
}
