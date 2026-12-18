using Kadans.Admin;
using Spectre.Console;

// The admin console (docs/DEPLOYMENT.md → The admin console). Sign in once, manage the accounts from a menu, and leave
// by "Sign out and quit" or Ctrl+C: either way the session is revoked on the server.

var options = Options.Parse(args, Environment.GetEnvironmentVariable("KADANS_API"));
if (options.Help)
{
    Console.WriteLine(Options.Usage);
    return 0;
}
if (options.Error is not null)
{
    Console.Error.WriteLine(options.Error); // plain: it must show before anything else works
    return 2;
}

using var http = new HttpClient { BaseAddress = options.Api, Timeout = TimeSpan.FromSeconds(30) };
http.DefaultRequestHeaders.AcceptLanguage.ParseAdd("en"); // the API's messages, in English
http.DefaultRequestHeaders.UserAgent.ParseAdd("Kadans-Admin/1.0");
var api = new AdminApi(http);

// Ctrl+C while a prompt waits: revoke the session before leaving, and give the cursor back.
Console.CancelKeyPress += (_, e) =>
{
    e.Cancel = true;
    api.SignOutAsync().Wait(TimeSpan.FromSeconds(10));
    AnsiConsole.Cursor.Show();
    AnsiConsole.MarkupLine("\n[grey]Signed out.[/]");
    Environment.Exit(130);
};

return await new AdminConsole(AnsiConsole.Console, api, options.Admin).RunAsync(CancellationToken.None);
