using System.Diagnostics;
using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;

namespace Kadans.Admin;

/// <summary>An answer the console shows as it is: the API's own message, or what went wrong on the way.</summary>
internal class AdminApiException(string message) : Exception(message);

/// <summary>The session is over (signed out elsewhere, expired, revoked): the console stops, and is run again.</summary>
internal sealed class SessionEndedException() : AdminApiException("The session ended (signed out elsewhere, or expired). Run the console again to sign in.");

/// <summary>
/// The API, as an admin uses it. The session lives in this object only, never on disk: signed in once (password, then
/// the two-factor code when the account has one), refreshed once when the access token runs out, revoked at
/// <see cref="SignOutAsync"/>. Only an admin account gets in: another is signed out at once.
/// </summary>
internal sealed class AdminApi(HttpClient http)
{
    internal static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web);

    private string? access;
    private string? refresh;

    /// <summary>The admin signed in, once <see cref="SignInAsync"/> (and the code) went through.</summary>
    public string? Username { get; private set; }

    public string? UserId { get; private set; }

    public string Server => http.BaseAddress?.ToString().TrimEnd('/') ?? string.Empty;

    /// <summary>The token to send back with the two-factor code when the account has one; null once signed in.</summary>
    public async Task<string?> SignInAsync(string username, string password, CancellationToken cancellationToken)
    {
        var session = await ReadAsync<LoginResponse>(
            await SendAsync(HttpMethod.Post, "auth/login", new { username, password }, authenticated: false, cancellationToken),
            cancellationToken);
        if (session.MfaRequired)
            return session.MfaToken ?? throw new AdminApiException("The server asked for a two-factor code but gave no way to send it.");
        await KeepAsync(session, cancellationToken);
        return null;
    }

    public async Task VerifyCodeAsync(string mfaToken, string code, CancellationToken cancellationToken)
    {
        var session = await ReadAsync<LoginResponse>(
            await SendAsync(HttpMethod.Post, "auth/mfa/verify", new { mfaToken, code }, authenticated: false, cancellationToken),
            cancellationToken);
        await KeepAsync(session, cancellationToken);
    }

    public Task<List<Account>> AccountsAsync(string? search, int page, int pageSize, CancellationToken cancellationToken) =>
        GetAsync<List<Account>>(
            $"users?page={page}&pageSize={pageSize}" + (string.IsNullOrWhiteSpace(search) ? string.Empty : "&search=" + Uri.EscapeDataString(search.Trim())),
            cancellationToken);

    public Task<List<FreeAccount>> FreeAccountsAsync(CancellationToken cancellationToken) =>
        GetAsync<List<FreeAccount>>("billing/free-accounts", cancellationToken);

    /// <summary>By username, or by a confirmed email address (the server finds it).</summary>
    public async Task<FreeAccount> AddFreeAccountAsync(string account, CancellationToken cancellationToken) =>
        await ReadAsync<FreeAccount>(await SendAsync(HttpMethod.Post, "billing/free-accounts", new { account }, true, cancellationToken), cancellationToken);

    public async Task RemoveFreeAccountAsync(string userId, CancellationToken cancellationToken) =>
        await CheckAsync(await SendAsync(HttpMethod.Delete, $"billing/free-accounts/{Uri.EscapeDataString(userId)}", null, true, cancellationToken), cancellationToken);

    public Task<AccountBilling> BillingAsync(string userId, CancellationToken cancellationToken) =>
        GetAsync<AccountBilling>($"billing/accounts/{Uri.EscapeDataString(userId)}", cancellationToken);

    public Task<BillingSummary> SummaryAsync(CancellationToken cancellationToken) =>
        GetAsync<BillingSummary>("billing/summary", cancellationToken);

    /// <summary>Signs the account out everywhere, and nobody can sign in to it again: there is no way back from here.</summary>
    public async Task DeactivateAsync(string userId, CancellationToken cancellationToken) =>
        await CheckAsync(await SendAsync(HttpMethod.Put, $"users/{Uri.EscapeDataString(userId)}/deactivate", null, true, cancellationToken), cancellationToken);

    /// <summary><c>live</c> (the process answers) or <c>ready</c> (it reaches its database too). Needs no session.</summary>
    public async Task<Health> HealthAsync(string which, CancellationToken cancellationToken)
    {
        var watch = Stopwatch.StartNew();
        using var response = await SendAsync(HttpMethod.Get, $"health/{which}", null, authenticated: false, cancellationToken);
        var word = (await response.Content.ReadAsStringAsync(cancellationToken)).Trim();
        return new Health(word.Length > 40 ? word[..40] : word, (int)response.StatusCode, watch.Elapsed);
    }

    /// <summary>Revokes the session on the server and forgets it here. Never fails: leaving must always work.</summary>
    public async Task SignOutAsync()
    {
        var token = refresh;
        access = refresh = null;
        Username = UserId = null;
        if (token is null)
            return;
        try
        {
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(10));
            using var response = await SendAsync(HttpMethod.Post, "auth/revoke", new { refreshToken = token }, authenticated: false, timeout.Token);
        }
        catch (Exception e) when (e is AdminApiException or OperationCanceledException)
        {
            // Unreachable now: the refresh token expires by itself.
        }
    }

    private async Task KeepAsync(LoginResponse session, CancellationToken cancellationToken)
    {
        if (session.DeletionScheduled)
            throw new AdminApiException("This account is closed and waiting to be erased: it cannot be used here.");
        if (session.AccessToken is null || session.RefreshToken is null)
            throw new AdminApiException("Signed in, but no session came back.");
        access = session.AccessToken;
        refresh = session.RefreshToken;

        var me = await GetAsync<CurrentUser>("users/me", cancellationToken);
        if (!me.Roles.Contains("Admin", StringComparer.OrdinalIgnoreCase))
        {
            await SignOutAsync();
            throw new AdminApiException("This account is not an admin.");
        }
        Username = me.Username;
        UserId = me.Id;
    }

    private async Task<T> GetAsync<T>(string path, CancellationToken cancellationToken) =>
        await ReadAsync<T>(await SendAsync(HttpMethod.Get, path, null, authenticated: true, cancellationToken), cancellationToken);

    /// <summary>One request; with the session, a 401 refreshes it once and tries again.</summary>
    private async Task<HttpResponseMessage> SendAsync(HttpMethod method, string path, object? body, bool authenticated, CancellationToken cancellationToken)
    {
        for (var attempt = 0; ; attempt++)
        {
            using var request = new HttpRequestMessage(method, path);
            if (body is not null)
                request.Content = JsonContent.Create(body, options: Json);
            if (authenticated)
            {
                if (access is null)
                    throw new SessionEndedException();
                request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", access);
            }

            HttpResponseMessage response;
            try
            {
                response = await http.SendAsync(request, cancellationToken);
            }
            catch (HttpRequestException e)
            {
                throw new AdminApiException($"Cannot reach {Server}: {e.Message}");
            }
            catch (TaskCanceledException) when (!cancellationToken.IsCancellationRequested)
            {
                throw new AdminApiException($"{Server} did not answer in time.");
            }

            if (authenticated && response.StatusCode == HttpStatusCode.Unauthorized && attempt == 0)
            {
                response.Dispose();
                if (await RefreshAsync(cancellationToken))
                    continue;
                throw new SessionEndedException();
            }
            return response;
        }
    }

    private async Task<bool> RefreshAsync(CancellationToken cancellationToken)
    {
        if (refresh is null)
            return false;
        using var response = await SendAsync(HttpMethod.Post, "auth/refresh", new { refreshToken = refresh }, authenticated: false, cancellationToken);
        if (!response.IsSuccessStatusCode)
        {
            access = refresh = null;
            return false;
        }
        var session = await response.Content.ReadFromJsonAsync<LoginResponse>(Json, cancellationToken);
        if (session?.AccessToken is null || session.RefreshToken is null)
        {
            access = refresh = null;
            return false;
        }
        access = session.AccessToken;
        refresh = session.RefreshToken;
        return true;
    }

    private static async Task<T> ReadAsync<T>(HttpResponseMessage response, CancellationToken cancellationToken)
    {
        using (response)
        {
            await ThrowUnlessSuccessAsync(response, cancellationToken);
            return await response.Content.ReadFromJsonAsync<T>(Json, cancellationToken)
                ?? throw new AdminApiException("The server answered with nothing.");
        }
    }

    private static async Task CheckAsync(HttpResponseMessage response, CancellationToken cancellationToken)
    {
        using (response)
            await ThrowUnlessSuccessAsync(response, cancellationToken);
    }

    private static async Task ThrowUnlessSuccessAsync(HttpResponseMessage response, CancellationToken cancellationToken)
    {
        if (response.IsSuccessStatusCode)
            return;
        if (response.StatusCode == HttpStatusCode.Forbidden)
            throw new AdminApiException("Refused: this needs an admin account.");
        throw new AdminApiException(await MessageAsync(response, cancellationToken));
    }

    /// <summary>The API's own words: the problem's detail and each validation message, else the status.</summary>
    internal static async Task<string> MessageAsync(HttpResponseMessage response, CancellationToken cancellationToken)
    {
        var status = $"HTTP {(int)response.StatusCode}";
        try
        {
            var problem = await response.Content.ReadFromJsonAsync<Problem>(Json, cancellationToken);
            var entries = problem?.Errors?.Select(e => e.Message).Where(m => !string.IsNullOrWhiteSpace(m)).ToList() ?? [];
            var main = problem?.Detail ?? problem?.Title;
            if (main is null && entries.Count == 0)
                return status;
            return string.Join(" ", new[] { main }.Concat(entries).Where(m => !string.IsNullOrWhiteSpace(m)).Distinct());
        }
        catch (Exception e) when (e is JsonException or NotSupportedException)
        {
            return status; // not JSON: a proxy's page, say
        }
    }
}
