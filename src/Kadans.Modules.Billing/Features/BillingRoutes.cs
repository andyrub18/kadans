using Kadans.Modules.Billing.Contracts;
using Kadans.Modules.Billing.Google;
using Kadans.SharedKernel.Http;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http.HttpResults;
using Microsoft.Extensions.Options;
using OneOf.Types;

namespace Kadans.Modules.Billing.Features;

internal static class BillingRoutes
{
    extension(IEndpointRouteBuilder routeBuilder)
    {
        public void MapBillingRoutes(BillingOptions options)
        {
            var billing = routeBuilder.MapGroup("/billing").WithTags("Billing").RequireAuthorization();

            billing.MapGet("/subscription", async Task<Results<Ok<SubscriptionStatusResponse>, ProblemHttpResult>> (Subscriptions service, HttpContext context, CancellationToken cancellationToken) =>
                    (await service.Status(cancellationToken)).ToHttp(context))
                .WithName("BillingSubscription")
                .WithSummary("This account's subscription")
                .WithDescription("Whether phones need a subscription (required), whether this account is paid up (hasAccess), and what a purchase must carry (accountHash, googleProductId).")
                .Produces<SubscriptionStatusResponse>();

            billing.MapPost("/google/purchases", async Task<Results<Ok<SubscriptionStatusResponse>, ProblemHttpResult>> (GooglePurchaseRequest request, Subscriptions service, HttpContext context, CancellationToken cancellationToken) =>
                    (await service.LinkGoogle(request, cancellationToken)).ToHttp(context))
                .WithName("BillingGooglePurchase")
                .WithSummary("Link a Google Play purchase")
                .WithDescription("After a purchase in the app, or to restore one: the server checks it with Google (it must be Kadans' subscription, made for this account), acknowledges it, and keeps it.")
                .ProducesProblem(StatusCodes.Status400BadRequest)
                .ProducesProblem(StatusCodes.Status409Conflict)
                .ProducesProblem(StatusCodes.Status503ServiceUnavailable);

            // Google Play's real-time developer notifications, pushed by Pub/Sub. Any 2xx acknowledges the message; an
            // error makes Pub/Sub retry, which is what a failed read from Google should do.
            routeBuilder.MapPost("/billing/google/notifications", async Task<IResult> (
                    HttpContext context,
                    PubSubPush push,
                    IPushAuthenticator authenticator,
                    Subscriptions service,
                    IOptions<BillingOptions> settings,
                    CancellationToken cancellationToken) =>
                {
                    if (!await authenticator.IsGooglePushAsync(context.Request.Headers.Authorization, cancellationToken))
                        return Results.Unauthorized();

                    var notification = DeveloperNotification.Decode(push.Message?.Data);
                    if (notification?.PackageName != settings.Value.Google.PackageName || notification.SubscriptionNotification?.PurchaseToken is not { } token)
                        return Results.NoContent(); // a test notification, another app's, or something Kadans does not sell

                    await service.SyncGoogle(token, notification.SubscriptionNotification.NotificationType == DeveloperNotification.Revoked, cancellationToken);
                    return Results.NoContent();
                })
                .AllowAnonymous()
                .WithTags("Billing")
                .WithName("BillingGoogleNotifications")
                .ExcludeFromDescription();

            // The free accounts, kept by an admin (the admin console, tools/Kadans.Admin): no restart, no ids to look up.
            // What an admin reads of the subscriptions (the admin console): one account's, and a count of all.
            var admin = routeBuilder.MapGroup("/billing").WithTags("Billing (admin)").RequireAuthorization(new AuthorizeAttribute { Roles = "Admin" });

            admin.MapGet("/accounts/{userId}", async Task<Ok<AdminBillingAccountResponse>> (string userId, AdminBilling service, CancellationToken cancellationToken) =>
                    TypedResults.Ok(await service.Account(userId, cancellationToken)))
                .WithName("BillingAdminAccount")
                .WithSummary("Admin: one account's subscription, and whether its phones get in")
                .WithDescription("The subscription that matters (paid up first, then the latest to end), as the app reads it; whether the account is free, and since when.")
                .ProducesProblem(StatusCodes.Status403Forbidden);

            admin.MapGet("/summary", async Task<Ok<BillingSummaryResponse>> (AdminBilling service, CancellationToken cancellationToken) =>
                    TypedResults.Ok(await service.Summary(cancellationToken)))
                .WithName("BillingAdminSummary")
                .WithSummary("Admin: the subscriptions at a glance")
                .WithDescription("Whether phones need a subscription, the free accounts, the accounts paid up, and the accounts by the state of their subscription.")
                .ProducesProblem(StatusCodes.Status403Forbidden);

            var free = routeBuilder.MapGroup("/billing/free-accounts").WithTags("Billing (admin)").RequireAuthorization(new AuthorizeAttribute { Roles = "Admin" });

            free.MapGet(string.Empty, async Task<Ok<List<FreeAccountResponse>>> (FreeAccounts service, CancellationToken cancellationToken) =>
                    TypedResults.Ok(await service.List(cancellationToken)))
                .WithName("BillingFreeAccounts")
                .WithSummary("Admin: the accounts whose phones are free")
                .WithDescription("Oldest first, with each account's username and email as they are now.")
                .Produces<List<FreeAccountResponse>>();

            free.MapPost(string.Empty, async Task<Results<Ok<FreeAccountResponse>, ProblemHttpResult>> (AddFreeAccountRequest request, FreeAccounts service, HttpContext context, CancellationToken cancellationToken) =>
                    (await service.Add(request, cancellationToken)).ToHttp(context))
                .WithName("BillingAddFreeAccount")
                .WithSummary("Admin: make an account's phones free")
                .WithDescription("By username, or by a confirmed email address (an unconfirmed one names nobody). Applies at once; adding an account already there changes nothing.")
                .Produces<FreeAccountResponse>()
                .ProducesProblem(StatusCodes.Status404NotFound);

            free.MapDelete("/{userId}", async Task<Results<Ok<Success>, ProblemHttpResult>> (string userId, FreeAccounts service, HttpContext context, CancellationToken cancellationToken) =>
                    (await service.Remove(userId, cancellationToken)).ToHttp(context))
                .WithName("BillingRemoveFreeAccount")
                .WithSummary("Admin: an account needs a subscription again")
                .WithDescription("Applies at once (when subscriptions are required). Removing an account not there changes nothing.")
                .Produces<Success>();

            if (options.FakeStore.Enabled)
            {
                billing.MapPost("/fake/purchases", async Task<Results<Ok<SubscriptionStatusResponse>, ProblemHttpResult>> (FakePurchaseRequest request, Subscriptions service, HttpContext context, CancellationToken cancellationToken) =>
                        (await service.Fake(request, cancellationToken)).ToHttp(context))
                    .WithName("BillingFakePurchase")
                    .WithSummary("Development: a subscription without a store")
                    .WithDescription("Only when Billing:FakeStore:Enabled (never in production): this account gets a subscription in that state, ending in that many days.");
            }
        }
    }
}
