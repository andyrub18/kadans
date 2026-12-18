namespace Kadans.Admin;

/// <summary>
/// The command line: <c>--api &lt;url&gt;</c> (else <c>$KADANS_API</c>, else production) and <c>--admin &lt;username&gt;</c>
/// (the name offered at sign-in). Production goes over https only; plain http is for a server on this machine.
/// </summary>
internal sealed record Options(Uri Api, string Admin, bool Help = false, string? Error = null)
{
    public const string Production = "https://api.kadansplanning.com";

    public const string Usage = """
        Kadans admin console: sign in once as an admin, then manage the accounts from a menu.

          dotnet run --project tools/Kadans.Admin [-- --api <url>] [--admin <username>]

          --api <url>        the server (default: $KADANS_API, else https://api.kadansplanning.com);
                             plain http only for one on this machine (http://localhost:5199)
          --admin <name>     the username offered at sign-in (default: admin)
          --help             this text
        """;

    public static Options Parse(IReadOnlyList<string> args, string? apiFromEnvironment)
    {
        var api = string.IsNullOrWhiteSpace(apiFromEnvironment) ? Production : apiFromEnvironment.Trim();
        var admin = "admin";
        for (var i = 0; i < args.Count; i++)
        {
            switch (args[i])
            {
                case "--help" or "-h":
                    return new Options(new Uri(Production + "/"), admin, Help: true);
                case "--api" when i + 1 < args.Count:
                    api = args[++i];
                    break;
                case "--admin" when i + 1 < args.Count:
                    admin = args[++i];
                    break;
                default:
                    return Failed($"Unknown argument: {args[i]} (--help lists them).");
            }
        }

        if (!Uri.TryCreate(api.TrimEnd('/') + "/", UriKind.Absolute, out var uri) || uri.Scheme is not ("https" or "http"))
            return Failed($"Not a server address: {api}");
        if (uri.Scheme == "http" && !uri.IsLoopback)
            return Failed($"{api} is plain http: an admin's password goes over https only (http is for a server on this machine).");
        return new Options(uri, admin);
    }

    private static Options Failed(string error) => new(new Uri(Production + "/"), "admin", Error: error);
}
