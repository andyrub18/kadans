namespace Kadans.Admin;

// What the console reads of the API's answers: its own copies of the contracts, so that the console never depends on a
// module's assembly. Enums arrive as their names (the API's JsonStringEnumConverter) and are kept as text.

internal sealed record LoginResponse(
    string? AccessToken,
    string? RefreshToken,
    bool MfaRequired = false,
    string? MfaToken = null,
    bool DeletionScheduled = false
);

internal sealed record CurrentUser(string Id, string Username, IReadOnlyCollection<string> Roles);

/// <summary>GET /users: an account as an admin sees it.</summary>
internal sealed record Account(
    string Id,
    string Username,
    string? Email,
    bool EmailConfirmed,
    string? DisplayName,
    DateTimeOffset CreatedAt,
    bool IsActive,
    bool IsAdmin,
    bool TwoFactorEnabled,
    bool HasPassword,
    DateTimeOffset? EraseAfter
);

/// <summary>GET /billing/free-accounts: username and email are null when the account is gone.</summary>
internal sealed record FreeAccount(
    string UserId,
    string? Username,
    string? Email,
    bool EmailConfirmed,
    string? DisplayName,
    DateTimeOffset AddedAt
);

/// <summary>GET /billing/accounts/{userId}.</summary>
internal sealed record AccountBilling(
    string UserId,
    bool Required,
    bool PhonesAllowed,
    bool Free,
    DateTimeOffset? FreeSince,
    string? State,
    string? Store,
    DateTimeOffset? ExpiresAt,
    bool AutoRenewing
);

/// <summary>GET /billing/summary.</summary>
internal sealed record BillingSummary(bool Required, int FreeAccounts, int PaidUp, Dictionary<string, int> ByState);

/// <summary>An RFC 9457 answer, as the API writes its errors.</summary>
internal sealed record Problem(string? Title, string? Detail, List<ProblemEntry>? Errors);

internal sealed record ProblemEntry(string? Code, string? Message);

/// <summary>A health endpoint's answer: its word ("Healthy"), its HTTP status, and how long it took.</summary>
internal sealed record Health(string Word, int Status, TimeSpan Took);
