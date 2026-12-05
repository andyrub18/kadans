using Kadans.Modules.Budget.Features;
using Kadans.Modules.Budget.Persistence;
using Kadans.SharedKernel.Modules;
using Kadans.SharedKernel.Persistence;
using Kadans.SharedKernel.Realtime;
using Kadans.SharedKernel.Users;
using Microsoft.AspNetCore.Routing;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.DependencyInjection;
using Quartz;

namespace Kadans.Modules.Budget;

/// <summary>Accounts, transactions, budgets and recurring money (HTG/USD). Owns the <c>budget</c> schema.</summary>
public sealed class BudgetModule : IModule
{
    public void AddServices(IServiceCollection services, IConfiguration configuration)
    {
        var connectionString = KadansDatabase.ConnectionString(configuration);
        // Pooled; each request's instance sees its caller's rows (UserScopedDbContext), and tells the owners' open apps
        // what changed (ILiveChanges).
        services.AddUserScopedDbContextPool<BudgetDbContext>(
            options =>
                options.UseNpgsql(
                    connectionString,
                    npgsql => npgsql.MigrationsHistoryTable("__ef_migrations_history", BudgetDbContext.Schema)
                ),
            (provider, context) => context.Live = provider.GetRequiredService<ILiveChanges>()
        );

        var budgetSection = configuration.GetSection(BudgetOptions.SectionName);
        services.Configure<BudgetOptions>(budgetSection);
        var budgetOptions = budgetSection.Get<BudgetOptions>() ?? new BudgetOptions();

        services.AddQuartz(quartz =>
        {
            quartz.AddJob<RecurringTransactionJob>(job => job.WithIdentity(RecurringTransactionJob.Key));
            quartz.AddTrigger(trigger =>
                trigger
                    .ForJob(RecurringTransactionJob.Key)
                    .WithIdentity("recurring-transactions-trigger", "budget")
                    .StartAt(DateBuilder.FutureDate(15, IntervalUnit.Second))
                    .WithSimpleSchedule(s => s.WithIntervalInMinutes(Math.Max(1, budgetOptions.RecurringIntervalMinutes)).RepeatForever())
            );
        });

        services.AddScoped<AccountService>();
        services.AddScoped<IUserDataEraser, BudgetUserDataEraser>();
        services.AddScoped<IUserDataExporter, BudgetUserDataExporter>();
        services.AddScoped<CategoryService>();
        services.AddScoped<TransactionService>();
        services.AddScoped<TransactionImportService>();
        services.AddScoped<CategoryLimitAlerts>();
        services.AddScoped<RecurringTransactionService>();
        services.AddScoped<BudgetSettingsService>();
        services.AddScoped<BudgetOverviewService>();
    }

    public Task InitializeAsync(IServiceProvider services, CancellationToken cancellationToken) =>
        services.MigrateIfConfiguredAsync<BudgetDbContext>(cancellationToken);

    public void MapEndpoints(IEndpointRouteBuilder endpoints)
    {
        endpoints.MapBudgetAccountRoutes();
        endpoints.MapBudgetCategoryRoutes();
        endpoints.MapBudgetTransactionRoutes();
        endpoints.MapBudgetImportRoutes();
        endpoints.MapBudgetRecurringRoutes();
        endpoints.MapBudgetSettingsRoutes();
        endpoints.MapBudgetOverviewRoutes();
    }
}

internal sealed class BudgetOptions
{
    public const string SectionName = "Budget";

    /// <summary>How often due recurring rules are turned into transactions.</summary>
    public int RecurringIntervalMinutes { get; set; } = 15;
}
