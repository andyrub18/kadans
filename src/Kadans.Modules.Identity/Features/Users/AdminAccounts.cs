using Kadans.Modules.Identity.Contracts;
using Kadans.Modules.Identity.Domain;
using Kadans.Modules.Identity.Persistence;
using Kadans.Modules.Identity.Security;
using Kadans.SharedKernel.Errors;
using Kadans.SharedKernel.Http;
using Microsoft.AspNetCore.Identity;
using Microsoft.EntityFrameworkCore;
using OneOf;

namespace Kadans.Modules.Identity.Features.Users;

/// <summary>
/// The accounts, for an admin (the admin console, <c>tools/Kadans.Admin</c>): newest first, or those whose username,
/// email or display name holds what was searched. The route asks for the Admin role; nothing here hands out a hash or a token.
/// </summary>
internal sealed class AdminAccounts(IdentityModuleDbContext dbContext, UserManager<ApplicationUser> userManager)
{
    /// <summary>Longer than any username or address: a search past it is not a search.</summary>
    public const int SearchLength = 256;

    private const string AdminRole = "Admin";

    public async Task<OneOf<ApplicationError, List<AdminAccountResponse>>> Search(
        string? search,
        int page,
        int pageSize,
        CancellationToken cancellationToken
    )
    {
        if (Paging.Check(page, pageSize) is { } pagingError)
            return pagingError;

        var users = dbContext.Users.AsNoTracking();
        var term = search?.Trim();
        if (!string.IsNullOrEmpty(term))
        {
            // Identity keeps the username and the address upper-cased for its own look-ups; the display name is not, so
            // the database does it. Every word must be somewhere: "joseph marie" finds Marie Joseph, whose username is
            // her Gmail address when she signed up with Google.
            var normalized = userManager.NormalizeName(term[..Math.Min(term.Length, SearchLength)]);
            foreach (var word in normalized.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries))
            {
                users = users.Where(u =>
                    (u.NormalizedUserName != null && u.NormalizedUserName.Contains(word))
                    || (u.NormalizedEmail != null && u.NormalizedEmail.Contains(word))
                    || (u.DisplayName != null && u.DisplayName.ToUpper().Contains(word)));
            }
        }

        var found = await users
            .OrderByDescending(u => u.CreatedAt)
            .ThenBy(u => u.Id)
            .Skip((page - 1) * pageSize)
            .Take(pageSize)
            .ToListAsync(cancellationToken);
        if (found.Count == 0)
            return new List<AdminAccountResponse>();

        var ids = found.Select(u => u.Id).ToList();
        var admins = await (
            from userRole in dbContext.UserRoles
            join role in dbContext.Roles on userRole.RoleId equals role.Id
            where role.Name == AdminRole && ids.Contains(userRole.UserId)
            select userRole.UserId
        ).ToListAsync(cancellationToken);
        var closing = await dbContext.AccountDeletions.AsNoTracking()
            .Where(d => d.ErasedAt == null && ids.Contains(d.UserId))
            .ToDictionaryAsync(d => d.UserId, d => d.EraseAfter, cancellationToken);

        return found.ConvertAll(u => new AdminAccountResponse(
            u.Id,
            u.UserName ?? string.Empty,
            u.Email,
            u.EmailConfirmed,
            u.DisplayName,
            u.CreatedAt,
            IsActive: !AccountLock.IsDeactivated(u),
            IsAdmin: admins.Contains(u.Id),
            u.TwoFactorEnabled,
            HasPassword: u.PasswordHash != null,
            EraseAfter: closing.TryGetValue(u.Id, out var eraseAfter) ? eraseAfter : null
        ));
    }
}
