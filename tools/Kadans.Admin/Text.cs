using System.Globalization;
using Spectre.Console;

namespace Kadans.Admin;

/// <summary>What the console writes: names made safe for the terminal, dates, states in words.</summary>
internal static class Text
{
    private static readonly char[] Separators = [' ', ',', ';', '\t', '\r', '\n'];

    /// <summary>"alice, bob  carol" → alice, bob, carol: each once, in the order typed.</summary>
    public static IReadOnlyList<string> Names(string? typed) =>
        (typed ?? string.Empty)
            .Split(Separators, StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToList();

    /// <summary>
    /// Someone's name or address, ready to print. It is theirs, so it is never markup (Spectre's [brackets]) nor a
    /// terminal code: control and format characters (an escape sequence, a right-to-left override) are dropped.
    /// </summary>
    public static string Safe(string? text)
    {
        return Markup.Escape(Clean(text));
    }

    /// <summary>
    /// An account on one line of a menu, at most <paramref name="width"/> characters: its username, then its name and
    /// its address in grey. An account made by Google sign-in has its address as username: written once.
    /// </summary>
    public static string AccountLine(string username, string? name, string? email, int width)
    {
        var first = Cut(Clean(username), width);
        var others = new[] { name, SameAs(email, username) ? null : email }.Select(Clean).Where(t => t.Length > 0);
        var rest = Cut(string.Join("  ", others), width - first.Length - 2);
        return Markup.Escape(first) + (rest.Length == 0 ? string.Empty : $"  [grey]{Markup.Escape(rest)}[/]");
    }

    public static bool SameAs(string? email, string? username) => string.Equals(email, username, StringComparison.OrdinalIgnoreCase);

    private static string Clean(string? text) =>
        new((text ?? string.Empty).Where(c => char.GetUnicodeCategory(c) is not (UnicodeCategory.Control or UnicodeCategory.Format)).ToArray());

    private static string Cut(string text, int width) =>
        text.Length <= width ? text : width < 2 ? string.Empty : text[..(width - 1)] + "…";

    /// <summary>A moment in the admin's own time zone.</summary>
    public static string When(DateTimeOffset? at) =>
        at?.ToLocalTime().ToString("yyyy-MM-dd HH:mm", CultureInfo.InvariantCulture) ?? "–";

    public static string Day(DateTimeOffset at) => at.ToLocalTime().ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);

    /// <summary>A subscription's state as the store reports it, in words.</summary>
    public static string State(string? state) => state switch
    {
        null => "none",
        "Pending" => "pending (payment not through yet)",
        "Trial" => "free trial",
        "Active" => "active",
        "GracePeriod" => "grace period (the store retries a payment)",
        "OnHold" => "on hold (payment failed)",
        "Paused" => "paused",
        "Canceled" => "canceled (paid up until it ends)",
        "Expired" => "expired",
        "Revoked" => "revoked (refunded)",
        _ => state,
    };
}
