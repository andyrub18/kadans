using Kadans.Modules.Billing.Domain;

namespace Kadans.Modules.Billing.Contracts;

/// <summary>
/// What the app needs to decide on a paywall, and to start a purchase.
/// </summary>
/// <param name="Required">Phones need a subscription. False until the store product is live: no paywall then.</param>
/// <param name="HasAccess">Paid up now (a trial, a grace period and a cancelled-but-paid month count).</param>
/// <param name="AccountHash">What the app hands the store with a purchase, so it can only ever be this account's.</param>
/// <param name="FakeStore">Development: purchases can be made without a store (<c>POST /billing/fake/purchases</c>).</param>
/// <param name="FreeAccess">This account's phones are free (an admin listed it): access without a subscription.</param>
public sealed record SubscriptionStatusResponse(
    bool Required,
    bool HasAccess,
    SubscriptionState? State,
    BillingStore? Store,
    DateTimeOffset? ExpiresAt,
    bool AutoRenewing,
    string AccountHash,
    string GoogleProductId,
    bool FakeStore,
    bool FreeAccess = false
);

/// <summary>A purchase the app just made (or found again: "Restore purchases"), for the server to check with Google.</summary>
public sealed record GooglePurchaseRequest(string PurchaseToken);

/// <summary>Development only: a subscription in this state, ending in that many days.</summary>
public sealed record FakePurchaseRequest(SubscriptionState State = SubscriptionState.Trial, int Days = 14);

/// <summary>Admin: make an account's phones free. <paramref name="Account"/> is its username, or its confirmed email address.</summary>
public sealed record AddFreeAccountRequest(string Account);

/// <summary>
/// One account's subscription as an admin sees it (the admin console): what the store says, and whether its phones get
/// in. <paramref name="State"/> is the subscription that matters (paid up first, then the latest to end), as the app
/// reads it; null when the account never bought one.
/// </summary>
/// <param name="PhonesAllowed">Whether a phone signed in to this account gets past the paywall and its reminders.</param>
public sealed record AdminBillingAccountResponse(
    string UserId,
    bool Required,
    bool PhonesAllowed,
    bool Free,
    DateTimeOffset? FreeSince,
    SubscriptionState? State,
    BillingStore? Store,
    DateTimeOffset? ExpiresAt,
    bool AutoRenewing
);

/// <summary>
/// The subscriptions at a glance (the admin console). <paramref name="ByState"/> counts accounts by the subscription
/// that matters for each, as the app reads it; <paramref name="PaidUp"/> the accounts whose subscription gives access.
/// </summary>
public sealed record BillingSummaryResponse(
    bool Required,
    int FreeAccounts,
    int PaidUp,
    IReadOnlyDictionary<SubscriptionState, int> ByState
);

/// <summary>An account whose phones are free. Username and email are null when the account is gone.</summary>
public sealed record FreeAccountResponse(
    string UserId,
    string? Username,
    string? Email,
    bool EmailConfirmed,
    string? DisplayName,
    DateTimeOffset AddedAt
);
