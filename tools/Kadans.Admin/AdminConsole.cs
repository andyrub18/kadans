using Spectre.Console;
using Spectre.Console.Rendering;

namespace Kadans.Admin;

/// <summary>
/// The menus: sign in once, then find accounts, make phones free or not, deactivate an account, read the subscriptions
/// and the server's health. Every name printed goes through <see cref="Text.Safe"/>: it is someone's, never markup.
/// </summary>
internal sealed class AdminConsole(IAnsiConsole console, AdminApi api, string defaultAdmin)
{
    public const int PageSize = 20;

    private const string Find = "Find accounts";
    private const string Recent = "Newest accounts";
    private const string Free = "Free accounts";
    private const string Subscriptions = "Subscriptions at a glance";
    private const string Status = "Server status";
    private const string Quit = "Sign out and quit";
    private const string Back = "Back";

    public async Task<int> RunAsync(CancellationToken cancellationToken)
    {
        console.Write(new Rule("[bold]Kadans admin[/]").LeftJustified());
        console.MarkupLine($"Server: [bold]{Text.Safe(api.Server)}[/]");
        if (!await SignInAsync(cancellationToken))
            return 1;

        try
        {
            while (true)
            {
                var choice = Choose($"Signed in as [bold]{Text.Safe(api.Username)}[/]. What next?", [Find, Recent, Free, Subscriptions, Status, Quit]);
                if (choice == Quit)
                    return 0;
                try
                {
                    switch (choice)
                    {
                        case Find:
                            var search = console.Prompt(new TextPrompt<string>("Username or email, or a piece of it:").AllowEmpty());
                            await BrowseAsync(string.IsNullOrWhiteSpace(search) ? null : search.Trim(), cancellationToken);
                            break;
                        case Recent:
                            await BrowseAsync(null, cancellationToken);
                            break;
                        case Free:
                            await FreeAccountsAsync(cancellationToken);
                            break;
                        case Subscriptions:
                            await SubscriptionsAsync(cancellationToken);
                            break;
                        case Status:
                            await StatusAsync(cancellationToken);
                            break;
                    }
                }
                catch (SessionEndedException)
                {
                    throw;
                }
                catch (AdminApiException e)
                {
                    Error(e.Message);
                }
            }
        }
        catch (SessionEndedException e)
        {
            Error(e.Message);
            return 1;
        }
        finally
        {
            await api.SignOutAsync();
            console.MarkupLine("[grey]Signed out.[/]");
        }
    }

    private async Task<bool> SignInAsync(CancellationToken cancellationToken)
    {
        for (var attempt = 1; attempt <= 3; attempt++)
        {
            var username = console.Prompt(new TextPrompt<string>("Admin username:").DefaultValue(defaultAdmin));
            var password = console.Prompt(new TextPrompt<string>("Password:").Secret());
            try
            {
                var mfaToken = await api.SignInAsync(username.Trim(), password, cancellationToken);
                if (mfaToken is not null)
                {
                    var code = console.Prompt(new TextPrompt<string>("Two-factor code:"));
                    await api.VerifyCodeAsync(mfaToken, code.Trim(), cancellationToken);
                }
                console.MarkupLine($"[green]Signed in as {Text.Safe(api.Username)}.[/]");
                return true;
            }
            catch (AdminApiException e)
            {
                Error(e.Message);
            }
        }
        Error("Three attempts failed: stopping here.");
        return false;
    }

    /// <summary>A page of accounts (all, newest first, or those found), then one of them, or another page.</summary>
    private async Task BrowseAsync(string? search, CancellationToken cancellationToken)
    {
        var page = 1;
        while (true)
        {
            var accounts = await api.AccountsAsync(search, page, PageSize, cancellationToken);
            if (accounts.Count == 0)
            {
                console.MarkupLine(page == 1 ? "No account found." : "No more accounts.");
                if (page == 1)
                    return;
                page--;
                continue;
            }

            var free = (await api.FreeAccountsAsync(cancellationToken)).Select(f => f.UserId).ToHashSet();
            console.Write(AccountsTable(accounts, free, page));

            var choices = accounts.Select(a => new Pick(AccountLabel(a), a)).ToList();
            if (accounts.Count == PageSize)
                choices.Add(new Pick("Next page"));
            if (page > 1)
                choices.Add(new Pick("Previous page"));
            choices.Add(new Pick(Back));

            var pick = console.Prompt(new SelectionPrompt<Pick>().Title("Open an account:").PageSize(PageSize + 4).UseConverter(p => p.Label).AddChoices(choices));
            switch (pick.Label)
            {
                case "Next page":
                    page++;
                    break;
                case "Previous page":
                    page--;
                    break;
                case Back:
                    return;
                default:
                    await AccountAsync(pick.Account!, cancellationToken);
                    break;
            }
        }
    }

    /// <summary>One account: who it is, how its phones stand, and what an admin can do with it.</summary>
    private async Task AccountAsync(Account account, CancellationToken cancellationToken)
    {
        const string makeFree = "Make its phones free";
        const string notFree = "Its phones need a subscription again";
        const string deactivate = "Deactivate the account…";

        while (true)
        {
            var billing = await api.BillingAsync(account.Id, cancellationToken);
            console.Write(AccountPanel(account, billing));

            var actions = new List<string> { billing.Free ? notFree : makeFree };
            if (account.IsActive && account.Id != api.UserId)
                actions.Add(deactivate);
            actions.Add(Back);

            try
            {
                switch (Choose("What now?", actions))
                {
                    case makeFree:
                        await api.AddFreeAccountAsync(account.Username, cancellationToken);
                        console.MarkupLine($"[green]{Text.Safe(account.Username)}'s phones are free now.[/]");
                        break;
                    case notFree:
                        if (console.Confirm($"{Text.Safe(account.Username)}'s phones will need a subscription. Go on?", defaultValue: false))
                        {
                            await api.RemoveFreeAccountAsync(account.Id, cancellationToken);
                            console.MarkupLine($"[green]{Text.Safe(account.Username)} is no longer a free account.[/]");
                        }
                        break;
                    case deactivate:
                        if (await DeactivateAsync(account, cancellationToken))
                            account = account with { IsActive = false };
                        break;
                    default:
                        return;
                }
            }
            catch (SessionEndedException)
            {
                throw;
            }
            catch (AdminApiException e)
            {
                Error(e.Message);
            }
        }
    }

    private async Task<bool> DeactivateAsync(Account account, CancellationToken cancellationToken)
    {
        console.MarkupLine(
            $"[yellow]Deactivating {Text.Safe(account.Username)} signs it out everywhere, and nobody can sign in to it again. " +
            "This console cannot undo it.[/]");
        var typed = console.Prompt(new TextPrompt<string>("Type the username to confirm (anything else cancels):").AllowEmpty());
        if (typed.Trim() != account.Username)
        {
            console.MarkupLine("Cancelled: nothing changed.");
            return false;
        }
        await api.DeactivateAsync(account.Id, cancellationToken);
        console.MarkupLine($"[green]{Text.Safe(account.Username)} is deactivated.[/]");
        return true;
    }

    private async Task FreeAccountsAsync(CancellationToken cancellationToken)
    {
        const string add = "Add accounts…";
        const string remove = "Remove accounts…";

        while (true)
        {
            var free = await api.FreeAccountsAsync(cancellationToken);
            console.Write(FreeTable(free));

            var actions = free.Count > 0 ? new List<string> { add, remove, Back } : [add, Back];
            switch (Choose("Free accounts:", actions))
            {
                case add:
                    var names = Text.Names(console.Prompt(new TextPrompt<string>("Usernames or confirmed emails, separated by spaces or commas:").AllowEmpty()));
                    foreach (var name in names)
                    {
                        try
                        {
                            var added = await api.AddFreeAccountAsync(name, cancellationToken);
                            console.MarkupLine($"[green]✓[/] {Text.Safe(name)}: free now ({Text.Safe(added.Username)})");
                        }
                        catch (SessionEndedException)
                        {
                            throw;
                        }
                        catch (AdminApiException e)
                        {
                            console.MarkupLine($"[red]✗[/] {Text.Safe(name)}: {Text.Safe(e.Message)}");
                        }
                    }
                    break;
                case remove:
                    var chosen = console.Prompt(new MultiSelectionPrompt<FreeAccount>()
                        .Title("Which ones? ([grey]space[/] to choose, [grey]enter[/] when done)")
                        .NotRequired()
                        .PageSize(20)
                        .UseConverter(FreeLabel)
                        .AddChoices(free));
                    if (chosen.Count == 0 || !console.Confirm($"Remove {chosen.Count} from the free accounts? Their phones will need a subscription.", defaultValue: false))
                        break;
                    foreach (var account in chosen)
                    {
                        await api.RemoveFreeAccountAsync(account.UserId, cancellationToken);
                        console.MarkupLine($"[green]✓[/] {FreeLabel(account)}: needs a subscription again");
                    }
                    break;
                default:
                    return;
            }
        }
    }

    private async Task SubscriptionsAsync(CancellationToken cancellationToken)
    {
        var summary = await api.SummaryAsync(cancellationToken);
        var table = new Table().Border(TableBorder.Rounded).AddColumn("").AddColumn(new TableColumn("Accounts").RightAligned());
        table.AddRow("Phones need a subscription", summary.Required ? "[green]yes[/]" : "[yellow]no (BILLING_REQUIRED is off)[/]");
        table.AddRow("[bold]Paid up[/] (trial, active, grace period, canceled until it ends)", $"[bold]{summary.PaidUp}[/]");
        table.AddRow("Free accounts", summary.FreeAccounts.ToString());
        foreach (var (state, count) in summary.ByState.OrderByDescending(s => s.Value))
            table.AddRow($"  {Text.Safe(Text.State(state))}", count.ToString());
        console.Write(table);
    }

    private async Task StatusAsync(CancellationToken cancellationToken)
    {
        var table = new Table().Border(TableBorder.Rounded).AddColumn("Check").AddColumn("Answer").AddColumn(new TableColumn("Time").RightAligned());
        foreach (var (which, meaning) in new[] { ("live", "the process answers"), ("ready", "it reaches its database too") })
        {
            var health = await api.HealthAsync(which, cancellationToken);
            var word = health.Status == 200 ? $"[green]{Text.Safe(health.Word)}[/]" : $"[red]{Text.Safe(health.Word)} (HTTP {health.Status})[/]";
            table.AddRow($"{which} [grey]({meaning})[/]", word, $"{health.Took.TotalMilliseconds:0} ms");
        }
        console.Write(table);
        console.MarkupLine("[grey]Graphs and logs: Grafana, through an SSH tunnel (docs/DEPLOYMENT.md → Monitoring).[/]");
    }

    private static Table AccountsTable(List<Account> accounts, HashSet<string> free, int page)
    {
        var table = new Table().Border(TableBorder.Rounded).Title(page > 1 ? $"page {page}" : string.Empty)
            .AddColumn("Username").AddColumn("Email").AddColumn("Signed up").AddColumn("Phones").AddColumn("Account");
        foreach (var a in accounts)
        {
            table.AddRow(
                Text.Safe(a.Username) + (a.IsAdmin ? " [blue](admin)[/]" : string.Empty),
                EmailCell(a),
                Text.Day(a.CreatedAt),
                free.Contains(a.Id) ? "[green]free[/]" : "[grey]–[/]",
                StateCell(a));
        }
        return table;
    }

    private static IRenderable AccountPanel(Account a, AccountBilling billing)
    {
        var grid = new Grid().AddColumn(new GridColumn().NoWrap().PadRight(2)).AddColumn();
        grid.AddRow("[grey]Username[/]", Text.Safe(a.Username) + (a.IsAdmin ? " [blue](admin)[/]" : string.Empty));
        grid.AddRow("[grey]Email[/]", EmailCell(a));
        if (!string.IsNullOrWhiteSpace(a.DisplayName))
            grid.AddRow("[grey]Name[/]", Text.Safe(a.DisplayName));
        grid.AddRow("[grey]Signed up[/]", Text.When(a.CreatedAt));
        grid.AddRow("[grey]Signs in with[/]", (a.HasPassword ? "a password" : "Google only") + (a.TwoFactorEnabled ? ", two-factor on" : string.Empty));
        grid.AddRow("[grey]Account[/]", StateCell(a));
        grid.AddRow("[grey]Phones[/]", billing.PhonesAllowed
            ? "[green]get in[/]" + (billing.Required ? string.Empty : " [grey](subscriptions are off)[/]")
            : "[yellow]see the paywall, and get no reminder pushes[/]");
        grid.AddRow("[grey]Free account[/]", billing.Free ? $"[green]yes[/], since {Text.Day(billing.FreeSince!.Value)}" : "no");
        grid.AddRow("[grey]Subscription[/]", billing.State is null
            ? "none"
            : $"{Text.Safe(Text.State(billing.State))} ({Text.Safe(billing.Store)})"
              + (billing.ExpiresAt is { } end ? $", {(billing.AutoRenewing ? "renews" : "ends")} {Text.When(end)}" : string.Empty));
        grid.AddRow("[grey]Id[/]", $"[grey]{Text.Safe(a.Id)}[/]");
        return new Panel(grid).Header(Text.Safe(a.Username)).Border(BoxBorder.Rounded);
    }

    private static string EmailCell(Account a) =>
        a.Email is null ? "[grey]–[/]" : Text.Safe(a.Email) + (a.EmailConfirmed ? string.Empty : " [yellow](not confirmed)[/]");

    private static string StateCell(Account a) =>
        a.EraseAfter is { } erase ? $"[red]closed, erased {Text.Day(erase)}[/]"
        : !a.IsActive ? "[red]deactivated[/]"
        : "[green]active[/]";

    private static string AccountLabel(Account a) =>
        Text.Safe(a.Username) + (a.Email is null ? string.Empty : $" [grey]{Text.Safe(a.Email)}[/]");

    private static string FreeLabel(FreeAccount f) =>
        f.Username is null ? $"[grey](account gone) {Text.Safe(f.UserId)}[/]" : Text.Safe(f.Username) + (f.Email is null ? string.Empty : $" [grey]{Text.Safe(f.Email)}[/]");

    private static Table FreeTable(List<FreeAccount> free)
    {
        var table = new Table().Border(TableBorder.Rounded).Title($"{free.Count} free account{(free.Count == 1 ? string.Empty : "s")}")
            .AddColumn("Username").AddColumn("Email").AddColumn("Free since");
        foreach (var f in free)
        {
            table.AddRow(
                f.Username is null ? "[grey](account gone)[/]" : Text.Safe(f.Username),
                f.Email is null ? "[grey]–[/]" : Text.Safe(f.Email) + (f.EmailConfirmed ? string.Empty : " [yellow](not confirmed)[/]"),
                Text.Day(f.AddedAt));
        }
        return table;
    }

    private string Choose(string title, IEnumerable<string> choices) =>
        console.Prompt(new SelectionPrompt<string>().Title(title).AddChoices(choices));

    private void Error(string message) => console.MarkupLine($"[red]{Text.Safe(message)}[/]");

    /// <summary>A line of a menu: an account, or a move (another page, back).</summary>
    private sealed record Pick(string Label, Account? Account = null);
}
