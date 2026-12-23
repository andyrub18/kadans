using Kadans.Admin;

namespace Kadans.Admin.Tests;

/// <summary>The command line (production over https, plain http only on this machine) and what the console prints.</summary>
public sealed class OptionsAndTextTests
{
    [Test]
    public async Task Production_is_the_server_unless_told_otherwise()
    {
        await Assert.That(Options.Parse([], null).Api).IsEqualTo(new Uri("https://api.kadansplanning.com/"));
        await Assert.That(Options.Parse([], "https://staging.example.com").Api).IsEqualTo(new Uri("https://staging.example.com/"));
        var options = Options.Parse(["--api", "http://localhost:5199", "--admin", "boss"], "https://ignored.example.com");
        await Assert.That(options.Api).IsEqualTo(new Uri("http://localhost:5199/"));
        await Assert.That(options.Admin).IsEqualTo("boss");
        await Assert.That(options.Error).IsNull();
    }

    [Test]
    public async Task A_password_never_goes_over_plain_http_to_another_machine()
    {
        await Assert.That(Options.Parse(["--api", "http://api.kadansplanning.com"], null).Error).Contains("plain http");
        await Assert.That(Options.Parse(["--api", "http://127.0.0.1:5199"], null).Error).IsNull();
        await Assert.That(Options.Parse(["--api", "ftp://example.com"], null).Error).IsNotNull();
        await Assert.That(Options.Parse(["--what"], null).Error).Contains("Unknown argument");
        await Assert.That(Options.Parse(["--help"], null).Help).IsTrue();
    }

    [Test]
    public async Task Several_names_are_read_however_they_are_separated()
    {
        await Assert.That(Text.Names("alice, bob  carol;dave\nBOB")).IsEquivalentTo(["alice", "bob", "carol", "dave"]);
        await Assert.That(Text.Names("   ")).IsEmpty();
        await Assert.That(Text.Names(null)).IsEmpty();
    }

    [Test]
    public async Task A_name_is_printed_as_written_never_as_markup_or_a_terminal_code()
    {
        await Assert.That(Text.Safe("[red]marie[/]")).IsEqualTo("[[red]]marie[[/]]");
        await Assert.That(Text.Safe("ma\u001b[31mrie")).IsEqualTo("ma[[31mrie"); // the escape is dropped, the rest kept
        await Assert.That(Text.Safe("eiram\u202Etxt.exe")).IsEqualTo("eiramtxt.exe"); // no right-to-left override
        await Assert.That(Text.Safe(null)).IsEqualTo(string.Empty);
    }

    [Test]
    public async Task An_account_takes_one_line_of_a_menu_and_a_google_address_is_written_once()
    {
        await Assert.That(Text.AccountLine("marie", "Marie Joseph", "m@example.com", 80)).IsEqualTo("marie  [grey]Marie Joseph  m@example.com[/]");
        await Assert.That(Text.AccountLine("mj@gmail.com", "Marie Joseph", "MJ@gmail.com", 80)).IsEqualTo("mj@gmail.com  [grey]Marie Joseph[/]");
        await Assert.That(Text.AccountLine("marie", null, null, 80)).IsEqualTo("marie");
        await Assert.That(Text.AccountLine("marie", "Marie Joseph", "m@example.com", 14)).IsEqualTo("marie  [grey]Marie …[/]");
        await Assert.That(Text.AccountLine("a-very-long-username", "Marie", null, 10)).IsEqualTo("a-very-lo…");
        await Assert.That(Text.AccountLine("ma[red]", "[bold]", null, 80)).IsEqualTo("ma[[red]]  [grey][[bold]][/]");
    }

    [Test]
    public async Task A_subscription_state_reads_in_words()
    {
        await Assert.That(Text.State("GracePeriod")).IsEqualTo("grace period (the store retries a payment)");
        await Assert.That(Text.State(null)).IsEqualTo("none");
        await Assert.That(Text.State("Something new")).IsEqualTo("Something new");
    }
}
