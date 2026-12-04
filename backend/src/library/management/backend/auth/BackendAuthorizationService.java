package library.management.backend.auth;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import library.management.backend.exception.ApiException;
import library.management.system.exception.DatabaseException;
import library.management.system.member.Member;
import library.management.system.model.MemberStatus;
import library.management.system.model.Role;
import library.management.system.model.User;

/** Request-principal authorization; does not consult the desktop static session. */
public final class BackendAuthorizationService {
    private final AccountRepository accounts;

    public BackendAuthorizationService() {
        this(new JdbcAccountRepository());
    }

    public BackendAuthorizationService(AccountRepository accounts) {
        this.accounts = accounts;
    }

    public User requireActiveUser(HttpServletRequest request) {
        BackendPrincipal principal = BackendSession.principal(request);
        if (principal == null) {
            throw new ApiException(401, "Authentication is required.");
        }
        Optional<User> result = findUser(principal.userId());
        if (result.isEmpty() || result.get().getStatus() != MemberStatus.ACTIVE
                || result.get().getRole() != principal.role()) {
            BackendSession.invalidate(request);
            throw new ApiException(401, "The account is no longer active. Please sign in again.");
        }
        return result.get();
    }

    public User requireLibrarian(HttpServletRequest request) {
        User user = requireActiveUser(request);
        if (user.getRole() != Role.LIBRARIAN) {
            throw new ApiException(403, "Librarian access is required.");
        }
        return user;
    }

    public User requireMember(HttpServletRequest request) {
        User user = requireActiveUser(request);
        if (user.getRole() != Role.MEMBER) {
            throw new ApiException(403, "Member access is required.");
        }
        Member member = findMember(user.getUserId())
                .orElseThrow(() -> new ApiException(403, "An active member profile is required."));
        if (member.getStatus() != MemberStatus.ACTIVE) {
            throw new ApiException(403, "An active member profile is required.");
        }
        return user;
    }

    public User requireMemberOwnership(HttpServletRequest request, String requestedMemberId) {
        User user = requireActiveUser(request);
        if (user.getRole() == Role.LIBRARIAN) return user;
        if (user.getRole() != Role.MEMBER) {
            throw new ApiException(403, "Member access is required.");
        }
        Member member = findMember(user.getUserId())
                .filter(value -> value.getStatus() == MemberStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(403, "An active member profile is required."));
        if (requestedMemberId == null || !member.getMemberId().equals(requestedMemberId)) {
            throw new ApiException(403, "Members may access only their own records.");
        }
        return user;
    }

    private Optional<User> findUser(long userId) {
        try {
            return accounts.findUserById(userId);
        } catch (DatabaseException exception) {
            throw new ApiException(503, "Account status could not be verified.");
        }
    }

    private Optional<Member> findMember(long userId) {
        try {
            return accounts.findMemberByUserId(userId);
        } catch (DatabaseException exception) {
            throw new ApiException(503, "Member access could not be verified.");
        }
    }
}
