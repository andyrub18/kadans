using System.Net;
using System.Net.Http.Json;
using System.Text;
using System.Text.Json;
using Kadans.Admin;

namespace Kadans.Admin.Tests;

/// <summary>
/// The API as the admin console sees it, in memory: an admin with a two-factor code, a person who is not one, the
/// accounts, the free accounts, sessions that expire and refresh. Every request is recorded.
/// </summary>
internal sealed class FakeKadans : HttpMessageHandler
{
    public const string AdminPassword = "Secret1!";
    public const string Code = "123456";

    public sealed record Seen(string Method, string Path, string? Body, string? Bearer);

    public List<Seen> Requests { get; } = [];
    public List<string> Revoked { get; } = [];
    public List<Account> Accounts { get; } =
    [
        Account("admin-id", "admin", "admin@kadans.test", admin: true),
        Account("marie-id", "marie", "marie@example.com"),
        Account("jean-id", "jean", "jean@example.com"),
    ];
    public List<FreeAccount> Free { get; } = [];
    public List<string> Deactivated { get; } = [];

    /// <summary>When true, the next authenticated call answers 401 (the access token ran out).</summary>
    public bool ExpireAccess { get; set; }

    /// <summary>When set, the first authenticated call to this path answers 401 (the session ran out while working).</summary>
    public string? ExpireOn { get; set; }

    public bool RefuseRefresh { get; set; }

    public bool AdminHasTwoFactor { get; set; } = true;

    private int generation;

    private string Access => $"access-{generation}";

    private string Refresh => $"refresh-{generation}";

    public HttpClient Client() => new(this) { BaseAddress = new Uri("https://api.test/") };

    public static Account Account(string id, string username, string? email, bool admin = false) =>
        new(id, username, email, EmailConfirmed: true, DisplayName: null, new DateTimeOffset(2026, 11, 1, 12, 0, 0, TimeSpan.Zero),
            IsActive: true, IsAdmin: admin, TwoFactorEnabled: admin, HasPassword: true, EraseAfter: null);

    protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
    {
        var path = request.RequestUri!.PathAndQuery.TrimStart('/');
        var body = request.Content is null ? null : await request.Content.ReadAsStringAsync(cancellationToken);
        var bearer = request.Headers.Authorization?.Parameter;
        Requests.Add(new Seen(request.Method.Method, path, body, bearer));
        var json = body is null ? default : JsonDocument.Parse(body).RootElement;

        switch (request.Method.Method, path)
        {
            case ("POST", "auth/login"):
                var username = json.GetProperty("username").GetString();
                var password = json.GetProperty("password").GetString();
                if (username == "admin" && password == AdminPassword)
                    return AdminHasTwoFactor ? Ok(new { mfaRequired = true, mfaToken = "mfa-token" }) : Ok(Session());
                if (username == "marie" && password == "Marie123!")
                    return Ok(Session());
                return Problem(HttpStatusCode.Unauthorized, "Invalid username or password.");
            case ("POST", "auth/mfa/verify"):
                return json.GetProperty("code").GetString() == Code ? Ok(Session()) : Problem(HttpStatusCode.Unauthorized, "The code is not valid.");
            case ("POST", "auth/refresh"):
                if (RefuseRefresh || json.GetProperty("refreshToken").GetString() != Refresh)
                    return Problem(HttpStatusCode.Unauthorized, "The session ended.");
                return Ok(Session());
            case ("POST", "auth/revoke"):
                Revoked.Add(json.GetProperty("refreshToken").GetString()!);
                return Ok(new { });
            case ("GET", "health/live" or "health/ready"):
                return new HttpResponseMessage(HttpStatusCode.OK) { Content = new StringContent("Healthy", Encoding.UTF8, "text/plain") };
        }

        // Everything else needs the session.
        if (bearer != Access || ExpireAccess || (ExpireOn is not null && path.StartsWith(ExpireOn)))
        {
            ExpireAccess = false;
            ExpireOn = null;
            return new HttpResponseMessage(HttpStatusCode.Unauthorized);
        }
        var signedIn = Accounts.FirstOrDefault(a => bearer == Access && a.Username == current);

        switch (request.Method.Method)
        {
            case "GET" when path == "users/me":
                return Ok(new { id = signedIn!.Id, username = signedIn.Username, roles = signedIn.IsAdmin ? new[] { "Admin" } : [] });
        }
        if (signedIn is not { IsAdmin: true })
            return new HttpResponseMessage(HttpStatusCode.Forbidden);

        switch (request.Method.Method)
        {
            case "GET" when path.StartsWith("users?"):
                var query = System.Web.HttpUtility.ParseQueryString(path[(path.IndexOf('?') + 1)..]);
                var search = query["search"];
                var page = int.Parse(query["page"]!);
                var size = int.Parse(query["pageSize"]!);
                var found = Accounts.Where(a => search is null || a.Username.Contains(search, StringComparison.OrdinalIgnoreCase)
                    || (a.Email ?? string.Empty).Contains(search, StringComparison.OrdinalIgnoreCase)).Skip((page - 1) * size).Take(size);
                return Ok(found);
            case "GET" when path == "billing/free-accounts":
                return Ok(Free);
            case "POST" when path == "billing/free-accounts":
                var wanted = json.GetProperty("account").GetString();
                var account = Accounts.FirstOrDefault(a => string.Equals(a.Username, wanted, StringComparison.OrdinalIgnoreCase));
                if (account is null)
                    return Problem(HttpStatusCode.NotFound, "No account has that username or confirmed email address.");
                var free = Free.FirstOrDefault(f => f.UserId == account.Id)
                    ?? new FreeAccount(account.Id, account.Username, account.Email, true, null, DateTimeOffset.UtcNow);
                if (!Free.Contains(free))
                    Free.Add(free);
                return Ok(free);
            case "DELETE" when path.StartsWith("billing/free-accounts/"):
                Free.RemoveAll(f => f.UserId == Uri.UnescapeDataString(path["billing/free-accounts/".Length..]));
                return Ok(new { });
            case "GET" when path.StartsWith("billing/accounts/"):
                var id = Uri.UnescapeDataString(path["billing/accounts/".Length..]);
                var isFree = Free.Any(f => f.UserId == id);
                return Ok(new AccountBilling(id, true, isFree, isFree, isFree ? DateTimeOffset.UtcNow : null, null, null, null, false));
            case "GET" when path == "billing/summary":
                return Ok(new BillingSummary(true, Free.Count, 1, new Dictionary<string, int> { ["Trial"] = 1, ["OnHold"] = 2 }));
            case "PUT" when path.StartsWith("users/") && path.EndsWith("/deactivate"):
                var target = path["users/".Length..^"/deactivate".Length];
                Deactivated.Add(target);
                var index = Accounts.FindIndex(a => a.Id == target);
                Accounts[index] = Accounts[index] with { IsActive = false };
                return Ok(new { id = target });
        }
        return new HttpResponseMessage(HttpStatusCode.NotFound);
    }

    private string? current;

    private object Session()
    {
        generation++;
        // Who signed in: the last login's username (enough for these tests).
        current = Requests.LastOrDefault(r => r.Path == "auth/login") is { Body: { } login }
            ? JsonDocument.Parse(login).RootElement.GetProperty("username").GetString()
            : current;
        return new { accessToken = Access, refreshToken = Refresh };
    }

    private static HttpResponseMessage Ok(object value) =>
        new(HttpStatusCode.OK) { Content = JsonContent.Create(value, options: AdminApi.Json) };

    private static HttpResponseMessage Problem(HttpStatusCode status, string detail) =>
        new(status) { Content = JsonContent.Create(new { title = status.ToString(), detail, errorCode = "x" }, options: AdminApi.Json) };
}
