package library.management.system.service;

import library.management.system.model.Role;

/**
 * Request-thread-scoped principal used by trusted server adapters. Callers must
 * verify the principal against the account store before opening a scope.
 */
public final class AuthorizationContext {
    private static final ThreadLocal<Principal> CURRENT = new ThreadLocal<>();

    private AuthorizationContext() { }

    public static long authenticatedUserId() {
        Principal principal = CURRENT.get();
        return principal == null ? 0 : principal.userId();
    }

    public static Role authenticatedRole() {
        Principal principal = CURRENT.get();
        return principal == null ? null : principal.role();
    }

    public static <T, E extends Exception> T withPrincipal(
            long userId, Role role, Work<T, E> work) throws E {
        if (userId <= 0 || role == null || work == null) {
            throw new IllegalArgumentException("A verified principal and operation are required.");
        }
        Principal previous = CURRENT.get();
        CURRENT.set(new Principal(userId, role));
        try {
            return work.run();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    @FunctionalInterface
    public interface Work<T, E extends Exception> {
        T run() throws E;
    }

    private record Principal(long userId, Role role) { }
}
