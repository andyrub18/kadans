using System.Net;
using Kadans.Admin;

namespace Kadans.Admin.Tests;

/// <summary>The admin console's session and calls: signed in once, refreshed when it runs out, revoked on leaving.</summary>
public sealed class AdminApiTests
{
    private readonly FakeKadans server = new();

    private async Task<AdminApi> SignedInAsync()
    {
        var api = new AdminApi(server.Client());
        var mfa = await api.SignInAsync("admin", FakeKadans.AdminPassword, CancellationToken.None);
        await api.VerifyCodeAsync(mfa!, FakeKadans.Code, CancellationToken.None);
        return api;
    }

    [Test]
    public async Task An_admin_signs_in_with_the_password_then_the_code()
    {
        var api = new AdminApi(server.Client());

        var mfa = await api.SignInAsync("admin", FakeKadans.AdminPassword, CancellationToken.None);
        await Assert.That(mfa).IsEqualTo("mfa-token");
        await Assert.That(api.Username).IsNull(); // not signed in before the code

        await api.VerifyCodeAsync(mfa!, FakeKadans.Code, CancellationToken.None);
        await Assert.That(api.Username).IsEqualTo("admin");
        await Assert.That(api.UserId).IsEqualTo("admin-id");
    }

    [Test]
    public async Task Without_two_factor_the_password_is_enough()
    {
        server.AdminHasTwoFactor = false;
        var api = new AdminApi(server.Client());

        await Assert.That(await api.SignInAsync("admin", FakeKadans.AdminPassword, CancellationToken.None)).IsNull();
        await Assert.That(api.Username).IsEqualTo("admin");
    }

    [Test]
    public async Task A_wrong_password_says_what_the_server_said()
    {
        var api = new AdminApi(server.Client());

        var refused = await Assert.ThrowsAsync<AdminApiException>(() => api.SignInAsync("admin", "nope", CancellationToken.None));
        await Assert.That(refused!.Message).IsEqualTo("Invalid username or password.");
    }

    [Test]
    public async Task Someone_who_is_not_an_admin_is_signed_out_at_once()
    {
        var api = new AdminApi(server.Client());

        var refused = await Assert.ThrowsAsync<AdminApiException>(() => api.SignInAsync("marie", "Marie123!", CancellationToken.None));
        await Assert.That(refused!.Message).IsEqualTo("This account is not an admin.");
        await Assert.That(server.Revoked).IsEquivalentTo(["refresh-1"]);
        await Assert.That(api.Username).IsNull();
    }

    [Test]
    public async Task A_call_after_the_access_token_ran_out_refreshes_it_once_and_goes_on()
    {
        var api = await SignedInAsync();
        server.ExpireAccess = true;

        var free = await api.FreeAccountsAsync(CancellationToken.None);

        await Assert.That(free).IsEmpty();
        var calls = server.Requests.Where(r => r.Path == "billing/free-accounts").ToList();
        await Assert.That(calls.Select(c => c.Bearer ?? "")).IsEquivalentTo(["access-1", "access-2"]); // refused, then with the new one
    }

    [Test]
    public async Task A_refused_refresh_ends_the_session()
    {
        var api = await SignedInAsync();
        server.ExpireAccess = true;
        server.RefuseRefresh = true;

        await Assert.ThrowsAsync<SessionEndedException>(() => api.FreeAccountsAsync(CancellationToken.None));
        // Nothing to send any more: the next call does not even try.
        var before = server.Requests.Count;
        await Assert.ThrowsAsync<SessionEndedException>(() => api.SummaryAsync(CancellationToken.None));
        await Assert.That(server.Requests.Count).IsEqualTo(before);
    }

    [Test]
    public async Task Leaving_revokes_the_session_once()
    {
        var api = await SignedInAsync();

        await api.SignOutAsync();
        await api.SignOutAsync();

        await Assert.That(server.Revoked).IsEquivalentTo(["refresh-1"]);
        await Assert.That(api.Username).IsNull();
    }

    [Test]
    public async Task A_search_goes_to_the_server_escaped()
    {
        var api = await SignedInAsync();

        var found = await api.AccountsAsync(" marie@example.com ", 1, 20, CancellationToken.None);

        await Assert.That(found.Select(a => a.Username)).IsEquivalentTo(["marie"]);
        await Assert.That(server.Requests.Last().Path).IsEqualTo("users?page=1&pageSize=20&search=marie%40example.com");
    }

    [Test]
    public async Task An_account_the_server_does_not_know_says_so()
    {
        var api = await SignedInAsync();

        var refused = await Assert.ThrowsAsync<AdminApiException>(() => api.AddFreeAccountAsync("ghost", CancellationToken.None));

        await Assert.That(refused!.Message).IsEqualTo("No account has that username or confirmed email address.");
    }

    [Test]
    public async Task A_page_that_is_not_json_reads_as_its_status()
    {
        var response = new HttpResponseMessage(HttpStatusCode.BadGateway) { Content = new StringContent("<html>502</html>") };

        await Assert.That(await AdminApi.MessageAsync(response, CancellationToken.None)).IsEqualTo("HTTP 502");
    }
}
