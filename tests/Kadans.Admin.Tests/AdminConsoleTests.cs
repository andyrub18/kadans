using Kadans.Admin;
using Spectre.Console.Testing;

namespace Kadans.Admin.Tests;

/// <summary>
/// The menus, driven as a person would with the keyboard: one sign-in for everything, several free accounts at once,
/// a deactivation only once the username is typed, and the session revoked however the console ends.
/// </summary>
public sealed class AdminConsoleTests
{
    // The main menu, in its order.
    private const int Find = 0, Free = 2, Subscriptions = 3, Status = 4, Quit = 5;

    private readonly FakeKadans server = new();
    private readonly TestConsole console = new();

    public AdminConsoleTests()
    {
        console.Interactive();
        console.Profile.Width = 160;
    }

    private void SignIn()
    {
        console.Input.PushKey(ConsoleKey.Enter); // the offered username: admin
        console.Input.PushTextWithEnter(FakeKadans.AdminPassword);
        console.Input.PushTextWithEnter(FakeKadans.Code);
    }

    private void Menu(int line)
    {
        for (var i = 0; i < line; i++)
            console.Input.PushKey(ConsoleKey.DownArrow);
        console.Input.PushKey(ConsoleKey.Enter);
    }

    private Task<int> RunAsync() => new AdminConsole(console, new AdminApi(server.Client()), "admin").RunAsync(CancellationToken.None);

    [Test]
    public async Task One_sign_in_adds_several_free_accounts_at_once_and_says_which_failed()
    {
        SignIn();
        Menu(Free);
        Menu(0); // Add accounts…
        console.Input.PushTextWithEnter("marie, ghost jean marie");
        Menu(2); // Back (Add, Remove, Back)
        Menu(Quit);

        var exit = await RunAsync();

        await Assert.That(exit).IsEqualTo(0);
        await Assert.That(server.Free.Select(f => f.Username ?? "")).IsEquivalentTo(["marie", "jean"]);
        var adds = server.Requests.Where(r => r is { Method: "POST", Path: "billing/free-accounts" }).ToList();
        await Assert.That(adds.Count).IsEqualTo(3); // marie once: typed twice
        await Assert.That(server.Requests.Count(r => r.Path == "auth/login")).IsEqualTo(1);
        await Assert.That(console.Output).Contains("ghost: No account has that username or confirmed email address.");
        await Assert.That(server.Revoked).IsEquivalentTo(["refresh-1"]);
    }

    [Test]
    [Arguments(15)]
    [Arguments(24)]
    public async Task A_long_list_never_outgrows_the_window_so_the_chosen_line_shows(int height)
    {
        for (var i = 0; i < 23; i++)
            server.Accounts.Add(FakeKadans.Account($"g{i}", $"person{i}@gmail.com", $"person{i}@gmail.com") with { DisplayName = "A Rather Long Name To Show" });
        console.Profile.Width = 60;
        console.Profile.Height = height;
        SignIn();
        Menu(Find);
        console.Input.PushTextWithEnter("gmail");
        Menu(0); // the first one
        Menu(0); // Make its phones free
        Menu(2); // Back (needs a subscription again, Deactivate, Back)
        Menu(21); // 20 accounts, Next page, Back
        Menu(Quit);

        await Assert.That(await RunAsync()).IsEqualTo(0);
        await Assert.That(server.Free.Select(f => f.Username ?? "")).IsEquivalentTo(["person0@gmail.com"]);
        // From the title to the last line of the menu as first drawn.
        var lines = console.Output.Split('\n').Select(l => l.TrimEnd()).ToList();
        var title = lines.FindIndex(l => l.Contains("Open an account:"));
        var end = lines.FindIndex(title, l => l.Contains("Move up and down"));
        await Assert.That(title).IsGreaterThan(0);
        await Assert.That(lines[title + 2]).StartsWith("> person0@gmail.com");
        await Assert.That(end - title + 1).IsLessThanOrEqualTo(height);
        await Assert.That(console.Output).Contains("Restore my purchase");
    }

    [Test]
    public async Task Someone_who_never_signed_in_has_no_account_and_the_console_says_why()
    {
        SignIn();
        Menu(Find);
        console.Input.PushTextWithEnter("nobody");
        Menu(Quit);

        await Assert.That(await RunAsync()).IsEqualTo(0);
        await Assert.That(console.Output).Contains("signed in with Google a first time");
    }

    [Test]
    public async Task An_account_is_deactivated_only_once_its_username_is_typed()
    {
        SignIn();
        Menu(Find);
        console.Input.PushTextWithEnter("jean");
        Menu(0); // jean
        Menu(1); // Deactivate the account…
        console.Input.PushTextWithEnter("jea"); // not the username: cancelled
        Menu(1); // Deactivate the account…
        console.Input.PushTextWithEnter("jean");
        Menu(1); // Back (the deactivation is gone from the actions)
        Menu(1); // Back, from the list (jean, Back)
        Menu(Quit);

        var exit = await RunAsync();

        await Assert.That(exit).IsEqualTo(0);
        await Assert.That(server.Deactivated).IsEquivalentTo(["jean-id"]);
        await Assert.That(console.Output).Contains("Cancelled: nothing changed.");
        await Assert.That(console.Output).Contains("jean is deactivated.");
    }

    [Test]
    public async Task The_signed_in_admin_cannot_deactivate_their_own_account()
    {
        SignIn();
        Menu(Find);
        console.Input.PushTextWithEnter("admin");
        Menu(0); // admin
        Menu(1); // Back: the only other action is "Make its phones free"
        Menu(1); // Back, from the list
        Menu(Quit);

        await Assert.That(await RunAsync()).IsEqualTo(0);
        await Assert.That(server.Deactivated).IsEmpty();
        await Assert.That(console.Output).DoesNotContain("Deactivate the account");
    }

    [Test]
    public async Task The_subscriptions_and_the_server_read_at_a_glance()
    {
        SignIn();
        Menu(Subscriptions);
        Menu(Status);
        Menu(Quit);

        await Assert.That(await RunAsync()).IsEqualTo(0);
        await Assert.That(console.Output).Contains("on hold (payment failed)");
        await Assert.That(console.Output).Contains("Healthy");
    }

    [Test]
    public async Task Three_failed_sign_ins_stop_the_console()
    {
        for (var i = 0; i < 3; i++)
        {
            console.Input.PushKey(ConsoleKey.Enter);
            console.Input.PushTextWithEnter("wrong");
        }

        await Assert.That(await RunAsync()).IsEqualTo(1);
        await Assert.That(console.Output).Contains("Three attempts failed");
        await Assert.That(server.Revoked).IsEmpty();
    }

    [Test]
    public async Task A_session_that_ends_stops_the_console_with_a_word()
    {
        SignIn();
        server.ExpireOn = "billing/free-accounts";
        server.RefuseRefresh = true;
        Menu(Free);

        await Assert.That(await RunAsync()).IsEqualTo(1);
        await Assert.That(console.Output).Contains("The session ended");
    }
}
