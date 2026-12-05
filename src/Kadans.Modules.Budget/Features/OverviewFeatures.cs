using Kadans.Modules.Budget.Contracts;
using Kadans.Modules.Budget.Domain;
using Kadans.Modules.Budget.Persistence;
using Kadans.SharedKernel.Errors;
using Kadans.SharedKernel.Http;
using Microsoft.AspNetCore.Http.HttpResults;
using Microsoft.EntityFrameworkCore;
using OneOf;

namespace Kadans.Modules.Budget.Features;

/// <summary>
/// The budget screen's first view in one answer (ARCHITECTURE → "Budget"). The screen used to wait for six requests
/// one after another, each a round trip to the server: from a phone, most of its wait, the server's work being a few
/// milliseconds. Here each thing is read once: the accounts with their balances, the categories, the base currency and
/// rates serve both the summary and the lists, where the separate endpoints read them again each.
/// </summary>
internal sealed class BudgetOverviewService(
    BudgetDbContext context,
    TransactionService transactions,
    AccountService accounts,
    RecurringTransactionService recurring
)
{
    public async Task<OneOf<ApplicationError, BudgetOverviewResponse>> Get(
        int year,
        int month,
        int pageSize,
        CancellationToken cancellationToken = default
    )
    {
        if (TransactionService.MonthCheck(year, month) is { } invalid)
            return invalid;
        if (Paging.Check(1, pageSize) is { } paging)
            return paging;

        var zone = await transactions.UserZone(cancellationToken);
        var allAccounts = await accounts.List(includeArchived: true);
        var allCategories = await context.Categories.AsNoTracking()
            .OrderBy(c => c.Kind).ThenBy(c => c.Name)
            .ToListAsync(cancellationToken);
        var baseCurrency = (await context.Profiles.AsNoTracking().FirstOrDefaultAsync(cancellationToken))?.BaseCurrency
            ?? Currency.Htg;
        var rates = await context.CurrencyRates.AsNoTracking().ToListAsync(cancellationToken);

        // The summary shows what is in use: the open accounts and the categories not archived, as GET /budget/summary.
        var summary = await transactions.Summarize(
            year, month, zone,
            [.. allCategories.Where(c => !c.IsArchived)],
            [.. allAccounts.Where(a => !a.IsArchived)],
            baseCurrency,
            rates.ToDictionary(r => r.Currency, r => r.RateInBase),
            cancellationToken
        );
        var (start, end) = TransactionService.MonthWindow(year, month, zone);
        var movements = await transactions.List(null, null, null, start, end, 1, pageSize);

        return new BudgetOverviewResponse(
            summary,
            allAccounts,
            [.. allCategories.Select(CategoryService.ToResponse)],
            movements,
            await recurring.List(),
            BudgetSettingsService.ToResponse(baseCurrency, rates)
        );
    }
}

internal static class BudgetOverviewRoutes
{
    extension(IEndpointRouteBuilder routeBuilder)
    {
        public void MapBudgetOverviewRoutes()
        {
            routeBuilder.MapGet("/budget/overview", async Task<Results<Ok<BudgetOverviewResponse>, ProblemHttpResult>> (
                        int year,
                        int month,
                        BudgetOverviewService service,
                        HttpContext context,
                        CancellationToken cancellationToken,
                        int pageSize = 50
                    ) =>
                    (await service.Get(year, month, pageSize, cancellationToken)).ToHttp(context))
                .WithTags("Budget")
                .RequireAuthorization()
                .WithName("BudgetOverview")
                .WithSummary("The budget screen's first view in one answer: the month's summary, every account and category, the month's first movements, the recurring rules and the rates")
                .ProducesProblem(StatusCodes.Status400BadRequest);
        }
    }
}
