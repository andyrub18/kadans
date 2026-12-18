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
        if (string.IsNullOrEmpty(text))
            return string.Empty;
        var kept = new string(text.Where(c => char.GetUnicodeCategory(c) is not (UnicodeCategory.Control or UnicodeCategory.Format)).ToArray());
        return Markup.Escape(kept);
    }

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
