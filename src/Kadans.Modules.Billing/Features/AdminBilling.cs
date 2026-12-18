using Kadans.Modules.Billing.Contracts;
using Kadans.Modules.Billing.Domain;
using Kadans.Modules.Billing.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Options;

namespace Kadans.Modules.Billing.Features;

/// <summary>
/// What an admin reads of the subscriptions (the admin console, <c>tools/Kadans.Admin</c>): one account's, and a
/// count of all. Read only; the routes ask for the Admin role.
/// </summary>
internal sealed class AdminBilling(BillingDbContext dbContext, IOptions<BillingOptions> options, TimeProvider time)
{
    public async Task<AdminBillingAccountResponse> Account(string userId, CancellationToken cancellationToken)
    {
        var now = time.GetUtcNow();
        var subscriptions = await dbContext.Subscriptions.IgnoreQueryFilters().AsNoTracking()
            .Where(s => s.UserId == userId)
            .ToListAsync(cancellationToken);
        var free = await dbContext.FreeAccounts.IgnoreQueryFilters().AsNoTracking()
            .FirstOrDefaultAsync(f => f.UserId == userId, cancellationToken);
        var best = Best(subscriptions, now);
        var required = options.Value.Required;
        return new AdminBillingAccountResponse(
            userId,
            required,
            PhonesAllowed: !required || free is not null || subscriptions.Any(s => s.GivesAccess(now)),
            Free: free is not null,
            FreeSince: free?.AddedAt,
            best?.State,
            best?.Store,
            best?.ExpiresAt,
            best?.AutoRenewing ?? false
        );
    }

    public async Task<BillingSummaryResponse> Summary(CancellationToken cancellationToken)
    {
        var now = time.GetUtcNow();
        var subscriptions = await dbContext.Subscriptions.IgnoreQueryFilters().AsNoTracking().ToListAsync(cancellationToken);
        var perAccount = subscriptions.GroupBy(s => s.UserId).Select(account => Best(account, now)!).ToList();
        return new BillingSummaryResponse(
            options.Value.Required,
            await dbContext.FreeAccounts.IgnoreQueryFilters().CountAsync(cancellationToken),
            perAccount.Count(s => s.GivesAccess(now)),
            perAccount.GroupBy(s => s.State).ToDictionary(g => g.Key, g => g.Count())
        );
    }

    /// <summary>The subscription that matters for one account: paid up first, then the latest to end (as the app reads it).</summary>
    internal static StoreSubscription? Best(IEnumerable<StoreSubscription> subscriptions, DateTimeOffset now) =>
        subscriptions.OrderByDescending(s => s.GivesAccess(now)).ThenByDescending(s => s.ExpiresAt).FirstOrDefault();
}
