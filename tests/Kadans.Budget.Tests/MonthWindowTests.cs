using Kadans.Modules.Budget.Features;

namespace Kadans.Budget.Tests;

/// <summary>
/// The month the summary and the budget's overview bound: the person's 1st at midnight to the next, in their time zone.
/// The overview's movements and its summary come from the same bounds, so one movement never lands in one and not the other.
/// </summary>
public class MonthWindowTests
{
    private static readonly TimeZoneInfo PortAuPrince = TimeZoneInfo.FindSystemTimeZoneById("America/Port-au-Prince");

    [Test]
    public async Task A_month_runs_from_midnight_on_the_1st_there_across_a_change_of_clocks()
    {
        // Summer time until the first Sunday of November: October starts at 04:00 UTC, December at 05:00.
        var (start, end) = TransactionService.MonthWindow(2026, 11, PortAuPrince);

        await Assert.That(start).IsEqualTo(DateTimeOffset.Parse("2026-11-01T04:00:00Z"));
        await Assert.That(end).IsEqualTo(DateTimeOffset.Parse("2026-12-01T05:00:00Z"));
    }

    [Test]
    public async Task December_ends_on_the_next_years_1st()
    {
        var (start, end) = TransactionService.MonthWindow(2026, 12, TimeZoneInfo.Utc);

        await Assert.That(start).IsEqualTo(DateTimeOffset.Parse("2026-12-01T00:00:00Z"));
        await Assert.That(end).IsEqualTo(DateTimeOffset.Parse("2027-01-01T00:00:00Z"));
    }

    [Test]
    public async Task Only_a_real_month_is_read()
    {
        await Assert.That(TransactionService.MonthCheck(2026, 12)).IsNull();
        await Assert.That(TransactionService.MonthCheck(2026, 13)).IsNotNull();
        await Assert.That(TransactionService.MonthCheck(2026, 0)).IsNotNull();
        await Assert.That(TransactionService.MonthCheck(1999, 5)).IsNotNull();
    }
}
