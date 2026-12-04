package library.management.system.service;

import java.util.Optional;
import library.management.system.dao.MemberDAO;
import library.management.system.dao.UserDAO;
import library.management.system.exception.DatabaseException;
import library.management.system.exception.InvalidInputException;
import library.management.system.model.MemberStatus;
import library.management.system.model.Role;
import library.management.system.model.User;

/** Checks either a scoped request principal or the existing desktop session. */
public final class AuthorizationService {
    private static final UserDAO USERS = new UserDAO();
    private static final MemberDAO MEMBERS = new MemberDAO();

    private AuthorizationService() { }

    /**
     * Opens a thread-local scope for a server-verified principal. The account is
     * reloaded here; the request's role is never trusted without a DB match.
     * The scope is restored in finally and cannot leak between servlet threads.
     */
    public static <T> T withAuthenticatedPrincipal(
            long userId, Role role, AuthenticatedWork<T> work)
            throws library.management.system.exception.LibraryException {
        if (userId <= 0 || role == null || work == null) {
            throw new InvalidInputException("An authenticated account is required.");
        }
        Optional<User> account = USERS.findById(userId);
        if (account.isEmpty() || account.get().getUserId() != userId
                || account.get().getStatus() != MemberStatus.ACTIVE
                || account.get().getRole() != role) {
            throw new InvalidInputException("The authenticated account could not be verified.");
        }
        return AuthorizationContext.withPrincipal(userId, role, work::run);
    }

    @FunctionalInterface
    public interface AuthenticatedWork<T> {
        T run() throws library.management.system.exception.LibraryException;
    }

    public static User requireActiveLibrarian(User presented)
            throws DatabaseException, InvalidInputException {
        long principalId = currentPrincipalId();
        if (presented == null || principalId <= 0 || presented.getUserId() != principalId) {
            throw new InvalidInputException("An authenticated librarian is required.");
        }
        return requireActiveLibrarian(principalId);
    }

    public static User requireActiveLibrarian(long actorId)
            throws DatabaseException, InvalidInputException {
        return requireActiveLibrarian(actorId, USERS::findById);
    }

    /** Package-private lookup seam keeps authorization regression tests database-free. */
    static User requireActiveLibrarian(long actorId, AccountLookup accounts)
            throws DatabaseException, InvalidInputException {
        long principalId = currentPrincipalId();
        if (principalId <= 0 || actorId != principalId) {
            throw new InvalidInputException("An authenticated librarian is required.");
        }
        User current = loadActiveSessionAccount(principalId, accounts);
        if (current.getRole() != Role.LIBRARIAN) {
            throw new InvalidInputException("An active librarian account is required.");
        }
        return current;
    }

    public static User requireLibrarianSession()
            throws DatabaseException, InvalidInputException {
        long principalId = currentPrincipalId();
        if (principalId <= 0) {
            throw new InvalidInputException("An authenticated librarian is required.");
        }
        return requireActiveLibrarian(principalId);
    }

    public static User requireCurrentUser(long userId)
            throws DatabaseException, InvalidInputException {
        long principalId = currentPrincipalId();
        if (principalId <= 0 || userId != principalId) {
            throw new InvalidInputException("You may only change your own account.");
        }
        return loadActiveSessionAccount(principalId);
    }

    public static User requireMemberScope(String memberId)
            throws DatabaseException, InvalidInputException {
        return requireMemberScope(memberId, USERS::findById,
                userId -> MEMBERS.findByUserId(userId)
                        .map(member -> member.getMemberId()));
    }

    /** Package-private lookup seam lets tests assert member scoping without MySQL. */
    static User requireMemberScope(
            String memberId, AccountLookup accounts, MemberIdLookup members)
            throws DatabaseException, InvalidInputException {
        long principalId = currentPrincipalId();
        if (principalId <= 0) {
            throw new InvalidInputException("An authenticated account is required.");
        }
        User current = loadActiveSessionAccount(principalId, accounts);
        if (current.getRole() == Role.LIBRARIAN) return current;
        if (current.getRole() != Role.MEMBER || memberId == null || memberId.isBlank()) {
            throw new InvalidInputException("This account cannot access member records.");
        }
        boolean ownsRecords = members.findMemberIdByUserId(principalId)
                .filter(ownedId -> ownedId.equals(memberId.trim()))
                .isPresent();
        if (!ownsRecords) {
            throw new InvalidInputException("Members may access only their own records.");
        }
        return current;
    }

    public static User requireAccountScope(long userId)
            throws DatabaseException, InvalidInputException {
        return requireAccountScope(userId, USERS::findById);
    }

    static User requireAccountScope(long userId, AccountLookup accounts)
            throws DatabaseException, InvalidInputException {
        long principalId = currentPrincipalId();
        if (principalId <= 0) {
            throw new InvalidInputException("An authenticated account is required.");
        }
        User current = loadActiveSessionAccount(principalId, accounts);
        if (current.getRole() == Role.LIBRARIAN) return current;
        if (current.getRole() != Role.MEMBER || userId != principalId) {
            throw new InvalidInputException("Members may access only their own account records.");
        }
        return current;
    }

    public static User requireActiveSessionUser(User presented) {
        long principalId = currentPrincipalId();
        try {
            if (presented == null || principalId <= 0
                    || principalId != presented.getUserId()) {
                throw new InvalidInputException("An authenticated account is required.");
            }
            return loadActiveSessionAccount(principalId);
        } catch (DatabaseException | InvalidInputException ex) {
            throw new SecurityException("The authenticated account could not be verified.");
        }
    }

    public static User requireActiveLibrarianForUi(User presented) {
        try {
            return requireActiveLibrarian(presented);
        } catch (DatabaseException | InvalidInputException ex) {
            throw new SecurityException("An active authenticated librarian is required.");
        }
    }

    private static User loadActiveSessionAccount(long userId)
            throws DatabaseException, InvalidInputException {
        return loadActiveSessionAccount(userId, USERS::findById);
    }

    private static User loadActiveSessionAccount(long principalId, AccountLookup accounts)
            throws DatabaseException, InvalidInputException {
        Optional<User> account = accounts.findById(principalId);
        if (account.isEmpty() || account.get().getUserId() != principalId
                || account.get().getStatus() != MemberStatus.ACTIVE) {
            if (AuthorizationContext.authenticatedUserId() == 0) {
                AuthenticatedSession.clear();
            }
            throw new InvalidInputException("The authenticated account is no longer active.");
        }
        return account.get();
    }

    private static long currentPrincipalId() {
        long scopedId = AuthorizationContext.authenticatedUserId();
        return scopedId > 0 ? scopedId : AuthenticatedSession.authenticatedUserId();
    }

    @FunctionalInterface
    interface AccountLookup {
        Optional<User> findById(long userId) throws DatabaseException;
    }

    @FunctionalInterface
    interface MemberIdLookup {
        Optional<String> findMemberIdByUserId(long userId) throws DatabaseException;
    }
}
