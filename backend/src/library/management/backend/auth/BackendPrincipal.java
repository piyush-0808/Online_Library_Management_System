package library.management.backend.auth;

import java.io.Serializable;
import library.management.system.model.Role;

/** Immutable identity snapshot stored in one Servlet container session. */
public record BackendPrincipal(long userId, Role role) implements Serializable {
    private static final long serialVersionUID = 1L;

    public BackendPrincipal {
        if (userId <= 0 || role == null) {
            throw new IllegalArgumentException("A valid account identity is required.");
        }
    }
}
