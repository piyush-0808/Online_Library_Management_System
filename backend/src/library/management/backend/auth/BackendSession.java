package library.management.backend.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.security.SecureRandom;
import java.util.Base64;
import library.management.system.model.User;

/** Session helpers isolated from the Swing application's static session. */
public final class BackendSession {
    public static final String PRINCIPAL_ATTRIBUTE = BackendSession.class.getName() + ".principal";
    public static final String CSRF_ATTRIBUTE = BackendSession.class.getName() + ".csrf";
    public static final int SESSION_TIMEOUT_SECONDS = 15 * 60;
    private static final SecureRandom RANDOM = new SecureRandom();

    private BackendSession() { }

    public static LoginSession establish(HttpServletRequest request, User user) {
        HttpSession previous = request.getSession(false);
        if (previous != null) {
            try {
                previous.invalidate();
            } catch (IllegalStateException ignored) {
                // A concurrent logout already invalidated this browser session.
            }
        }
        HttpSession session = request.getSession(true);
        session.setMaxInactiveInterval(SESSION_TIMEOUT_SECONDS);
        session.setAttribute(PRINCIPAL_ATTRIBUTE,
                new BackendPrincipal(user.getUserId(), user.getRole()));
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String csrf = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        session.setAttribute(CSRF_ATTRIBUTE, csrf);
        return new LoginSession(session, csrf);
    }

    public static BackendPrincipal principal(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) return null;
        try {
            Object principal = session.getAttribute(PRINCIPAL_ATTRIBUTE);
            return principal instanceof BackendPrincipal value ? value : null;
        } catch (IllegalStateException ignored) {
            return null;
        }
    }

    public static String csrfToken(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) return null;
        try {
            Object token = session.getAttribute(CSRF_ATTRIBUTE);
            return token instanceof String value ? value : null;
        } catch (IllegalStateException ignored) {
            return null;
        }
    }

    public static void invalidate(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {
                // Idempotent logout: another request may already have invalidated it.
            }
        }
    }

    public record LoginSession(HttpSession session, String csrfToken) { }
}
