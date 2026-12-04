package library.management.system.service;

import java.util.concurrent.atomic.AtomicReference;
import library.management.system.model.MemberStatus;
import library.management.system.model.Role;
import library.management.system.model.User;

/** Holds an immutable snapshot of the authenticated account for this process. */
public final class AuthenticatedSession {
    private static final AtomicReference<Principal> CURRENT = new AtomicReference<>();

    private AuthenticatedSession() { }

    static void establish(User user) {
        if (user == null || user.getUserId() <= 0) {
            clear();
            return;
        }
        CURRENT.set(new Principal(user.getUserId(), user.getUsername(), user.getRole(),
                user.getStatus(), user.getFullName(), user.getEmail(), user.getPhone()));
    }

    /** Returns a detached view; mutations to it cannot change session identity or role. */
    public static User currentUser() {
        Principal principal = CURRENT.get();
        return principal == null ? null : principal.toUser();
    }

    /** The only identity value authorization code should use for this session. */
    public static long authenticatedUserId() {
        Principal principal = CURRENT.get();
        return principal == null ? 0 : principal.userId();
    }

    public static void clear() {
        CURRENT.set(null);
    }

    private record Principal(long userId, String username, Role role, MemberStatus status,
            String fullName, String email, String phone) {
        private User toUser() {
            // Session views intentionally omit password hashes, salts, and scheme metadata.
            return new User(userId, username, null, null, null, 0,
                    role, status, fullName, email, phone);
        }
    }
}
