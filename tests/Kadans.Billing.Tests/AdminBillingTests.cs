using Kadans.Modules.Billing.Domain;
using Kadans.Modules.Billing.Features;
using Kadans.Modules.Billing.Persistence;
using Microsoft.Data.Sqlite;
using Microsoft.Extensions.DependencyInjection;

namespace Kadans.Billing.Tests;

/// <summary>
/// What the admin console reads of the subscriptions: one account's, as the app reads it, and a count of all, each
/// account counted once by the subscription that matters for it.
/// </summary>
public sealed class AdminBillingTests : IAsyncDisposable
{
    private readonly SqliteConnection connection = new("DataSource=:memory:");
    private readonly ServiceProvider services;
    private readonly DateTimeOffset now;

    public AdminBillingTests()
    {
        connection.Open();
        services = BillingTestServices.Build(connection);
        now = services.GetRequiredService<ManualClock>().GetUtcNow();
    }

    public async ValueTask DisposeAsync()
    {
        await services.DisposeAsync();
        await connection.DisposeAsync();
    }

    private async Task AddAsync(string userId, SubscriptionState state, TimeSpan endsIn, string? key = null)
    {
        await using var scope = services.CreateAsyncScope();
        var db = scope.ServiceProvider.GetRequiredService<BillingDbContext>();
        db.Subscriptions.Add(new StoreSubscription
        {
            UserId = userId,
            Store = BillingStore.Google,
            StoreKey = key ?? $"{userId}-{state}",
            ProductId = "kadans_mobile",
            State = state,
            ExpiresAt = now + endsIn,
            AutoRenewing = state is SubscriptionState.Active or SubscriptionState.Trial,
            CreatedAt = now,
            UpdatedAt = now,
        });
        await db.SaveChangesAsync();
    }

    private async Task FreeAsync(string userId)
    {
        await using var scope = services.CreateAsyncScope();
        var db = scope.ServiceProvider.GetRequiredService<BillingDbContext>();
        db.FreeAccounts.Add(new FreeAccount { UserId = userId, AddedBy = "admin-id", AddedAt = now });
        await db.SaveChangesAsync();
    }

    private async Task<T> ReadAsync<T>(Func<AdminBilling, Task<T>> read)
    {
        await using var scope = services.CreateAsyncScope();
        return await read(scope.ServiceProvider.GetRequiredService<AdminBilling>());
    }

    [Test]
    public async Task An_account_shows_the_subscription_that_matters_and_whether_its_phones_get_in()
    {
        // An old subscription ended, a new one is in its trial: the trial is what the app shows.
        await AddAsync("marie", SubscriptionState.Expired, TimeSpan.FromDays(-30), key: "old");
        await AddAsync("marie", SubscriptionState.Trial, TimeSpan.FromDays(10), key: "new");
        await AddAsync("jean", SubscriptionState.OnHold, TimeSpan.FromDays(-1));
        await FreeAsync("pierre");

        var marie = await ReadAsync(a => a.Account("marie", CancellationToken.None));
        var jean = await ReadAsync(a => a.Account("jean", CancellationToken.None));
        var pierre = await ReadAsync(a => a.Account("pierre", CancellationToken.None));
        var nobody = await ReadAsync(a => a.Account("nobody", CancellationToken.None));

        await Assert.That(marie.State).IsEqualTo(SubscriptionState.Trial);
        await Assert.That(marie.PhonesAllowed).IsTrue();
        await Assert.That(marie.Free).IsFalse();
        await Assert.That(jean.State).IsEqualTo(SubscriptionState.OnHold);
        await Assert.That(jean.PhonesAllowed).IsFalse();
        await Assert.That(pierre.Free).IsTrue();
        await Assert.That(pierre.FreeSince).IsEqualTo(now);
        await Assert.That(pierre.PhonesAllowed).IsTrue();
        await Assert.That(pierre.State).IsNull();
        await Assert.That(nobody.PhonesAllowed).IsFalse();
        await Assert.That(nobody.Required).IsTrue();
    }

    [Test]
    public async Task The_summary_counts_each_account_once_by_the_subscription_that_matters()
    {
        await AddAsync("marie", SubscriptionState.Expired, TimeSpan.FromDays(-30), key: "old");
        await AddAsync("marie", SubscriptionState.Active, TimeSpan.FromDays(20), key: "new");
        await AddAsync("jean", SubscriptionState.Trial, TimeSpan.FromDays(10));
        await AddAsync("rose", SubscriptionState.Canceled, TimeSpan.FromDays(5)); // paid up until it ends
        await AddAsync("paul", SubscriptionState.Canceled, TimeSpan.FromDays(-5)); // ended
        await AddAsync("luc", SubscriptionState.OnHold, TimeSpan.FromDays(-1));
        await FreeAsync("pierre");
        await FreeAsync("anne");

        var summary = await ReadAsync(a => a.Summary(CancellationToken.None));

        await Assert.That(summary.Required).IsTrue();
        await Assert.That(summary.FreeAccounts).IsEqualTo(2);
        await Assert.That(summary.PaidUp).IsEqualTo(3); // marie, jean, rose
        await Assert.That(summary.ByState[SubscriptionState.Active]).IsEqualTo(1);
        await Assert.That(summary.ByState[SubscriptionState.Trial]).IsEqualTo(1);
        await Assert.That(summary.ByState[SubscriptionState.Canceled]).IsEqualTo(2);
        await Assert.That(summary.ByState[SubscriptionState.OnHold]).IsEqualTo(1);
        await Assert.That(summary.ByState.ContainsKey(SubscriptionState.Expired)).IsFalse(); // marie's old one is not counted
    }
}
