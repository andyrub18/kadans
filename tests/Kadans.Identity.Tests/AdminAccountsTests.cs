using Kadans.Modules.Identity.Domain;
using Kadans.Modules.Identity.Features.Users;
using Kadans.Modules.Identity.Persistence;
using Microsoft.AspNetCore.Identity;
using Microsoft.Data.Sqlite;
using Microsoft.Extensions.DependencyInjection;

namespace Kadans.Identity.Tests;

/// <summary>
/// The accounts an admin lists in the admin console: newest first, found by a piece of their username or address
/// whatever its case, and what each one is (deactivated, an admin, closed and waiting to be erased).
/// </summary>
public sealed class AdminAccountsTests : IAsyncDisposable
{
    private static readonly DateTimeOffset Start = new(2026, 11, 1, 12, 0, 0, TimeSpan.Zero);

    private readonly SqliteConnection connection = new("DataSource=:memory:");
    private readonly ServiceProvider services;

    public AdminAccountsTests()
    {
        connection.Open();
        services = IdentityTestServices.Build(connection);
    }

    public async ValueTask DisposeAsync()
    {
        await services.DisposeAsync();
        await connection.DisposeAsync();
    }

    private async Task<string> UserAsync(string username, string? email, int day, string? password = "Secret123!", string? name = null)
    {
        await using var scope = services.CreateAsyncScope();
        var users = scope.ServiceProvider.GetRequiredService<UserManager<ApplicationUser>>();
        var user = new ApplicationUser { UserName = username, Email = email, DisplayName = name, CreatedAt = Start.AddDays(day) };
        var created = password is null ? await users.CreateAsync(user) : await users.CreateAsync(user, password);
        await Assert.That(created.Succeeded).IsTrue();
        return user.Id;
    }

    private async Task<List<Kadans.Modules.Identity.Contracts.AdminAccountResponse>> SearchAsync(string? search, int page = 1, int pageSize = 50)
    {
        await using var scope = services.CreateAsyncScope();
        var result = await scope.ServiceProvider.GetRequiredService<AdminAccounts>().Search(search, page, pageSize, CancellationToken.None);
        await Assert.That(result.IsT1).IsTrue();
        return result.AsT1;
    }

    [Test]
    public async Task The_newest_accounts_come_first_a_page_at_a_time()
    {
        await UserAsync("first", "first@example.com", 1);
        await UserAsync("second", "second@example.com", 2);
        await UserAsync("third", "third@example.com", 3);

        await Assert.That((await SearchAsync(null)).Select(a => a.Username)).IsEquivalentTo(["third", "second", "first"]);
        await Assert.That((await SearchAsync(null, page: 2, pageSize: 2)).Select(a => a.Username)).IsEquivalentTo(["first"]);
    }

    [Test]
    public async Task A_search_finds_a_piece_of_the_username_or_the_address_whatever_its_case()
    {
        await UserAsync("marie", "marie.joseph@example.com", 1);
        await UserAsync("jean", "jean@gmail.com", 2);
        await UserAsync("pierre", "p@example.org", 3);

        await Assert.That((await SearchAsync("JOSEPH")).Select(a => a.Username)).IsEquivalentTo(["marie"]);
        await Assert.That((await SearchAsync("  ERR  ")).Select(a => a.Username)).IsEquivalentTo(["pierre"]);
        await Assert.That((await SearchAsync("gmail")).Select(a => a.Username)).IsEquivalentTo(["jean"]);
        await Assert.That(await SearchAsync("nobody")).IsEmpty();
    }

    [Test]
    public async Task A_person_is_found_by_their_name_its_words_in_any_order()
    {
        // As Google sign-in makes them: the address is the username, the name is the display name.
        await UserAsync("mj1990@gmail.com", "mj1990@gmail.com", 1, password: null, name: "Marie Joseph");
        await UserAsync("mlouis@gmail.com", "mlouis@gmail.com", 2, password: null, name: "Marie Louis");

        await Assert.That((await SearchAsync("marie")).Select(a => a.Username)).IsEquivalentTo(["mlouis@gmail.com", "mj1990@gmail.com"]);
        await Assert.That((await SearchAsync("joseph  marie")).Select(a => a.Username)).IsEquivalentTo(["mj1990@gmail.com"]);
        await Assert.That((await SearchAsync("marie mj1990")).Select(a => a.Username)).IsEquivalentTo(["mj1990@gmail.com"]);
        await Assert.That(await SearchAsync("joseph louis")).IsEmpty();
    }

    [Test]
    public async Task Each_account_says_what_it_is_and_never_hands_out_a_secret()
    {
        var admin = await UserAsync("boss", "boss@example.com", 1);
        var googleOnly = await UserAsync("google", "google@gmail.com", 2, password: null);
        var gone = await UserAsync("gone", "gone@example.com", 3);
        var closing = await UserAsync("closing", "closing@example.com", 4);
        await using (var scope = services.CreateAsyncScope())
        {
            var roles = scope.ServiceProvider.GetRequiredService<RoleManager<IdentityRole>>();
            var users = scope.ServiceProvider.GetRequiredService<UserManager<ApplicationUser>>();
            await roles.CreateAsync(new IdentityRole("Admin"));
            await users.AddToRoleAsync((await users.FindByIdAsync(admin))!, "Admin");
            var deactivated = (await users.FindByIdAsync(gone))!;
            await users.SetLockoutEnabledAsync(deactivated, true);
            await users.SetLockoutEndDateAsync(deactivated, DateTimeOffset.MaxValue);
            var db = scope.ServiceProvider.GetRequiredService<IdentityModuleDbContext>();
            db.AccountDeletions.Add(new AccountDeletion { UserId = closing, RequestedAt = Start, EraseAfter = Start.AddDays(7) });
            await db.SaveChangesAsync();
        }

        var accounts = (await SearchAsync(null)).ToDictionary(a => a.Username);

        await Assert.That(accounts["boss"].IsAdmin).IsTrue();
        await Assert.That(accounts["google"].IsAdmin).IsFalse();
        await Assert.That(accounts["google"].HasPassword).IsFalse();
        await Assert.That(accounts["boss"].HasPassword).IsTrue();
        await Assert.That(accounts["gone"].IsActive).IsFalse();
        await Assert.That(accounts["boss"].IsActive).IsTrue();
        await Assert.That(accounts["closing"].EraseAfter).IsEqualTo(Start.AddDays(7));
        await Assert.That(accounts["boss"].EraseAfter).IsNull();
        await Assert.That(googleOnly).IsNotEmpty();
        // The response carries no hash, stamp or token: only what the record declares.
        var fields = typeof(Kadans.Modules.Identity.Contracts.AdminAccountResponse).GetProperties().Select(p => p.Name).ToList();
        await Assert.That(fields.Any(f => f.Contains("Hash") || f.Contains("Stamp") || f.Contains("Token"))).IsFalse();
    }

    [Test]
    public async Task A_page_out_of_bounds_is_refused()
    {
        await using var scope = services.CreateAsyncScope();
        var service = scope.ServiceProvider.GetRequiredService<AdminAccounts>();

        await Assert.That((await service.Search(null, 0, 50, CancellationToken.None)).IsT0).IsTrue();
        await Assert.That((await service.Search(null, 1, 101, CancellationToken.None)).IsT0).IsTrue();
    }
}
