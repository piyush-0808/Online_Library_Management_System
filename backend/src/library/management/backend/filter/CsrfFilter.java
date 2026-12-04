package library.management.backend.filter;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import library.management.backend.auth.BackendSession;
import library.management.backend.dto.ApiResponse;
import library.management.backend.util.JsonUtil;

/** CSRF guard for cookie-authenticated state changes; no CORS access is granted. */
public final class CsrfFilter implements Filter {
    private static final String LOGIN_PATH = "/api/auth/login";
    private static final String REQUEST_HEADER = "X-Requested-With";
    private static final String CSRF_HEADER = "X-CSRF-Token";

    @Override
    public void doFilter(ServletRequest rawRequest, ServletResponse rawResponse, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) rawRequest;
        HttpServletResponse response = (HttpServletResponse) rawResponse;
        String method = request.getMethod().toUpperCase(Locale.ROOT);
        if (!isStateChanging(method)) {
            chain.doFilter(request, response);
            return;
        }

        if (isLogin(request) || isPublicRegistration(request)) {
            if (!"XMLHttpRequest".equals(request.getHeader(REQUEST_HEADER))
                    || !sameOriginWhenProvided(request)) {
                writeCsrfError(response, 403, "Request origin could not be verified.");
                return;
            }
            chain.doFilter(request, response);
            return;
        }

        String expected = BackendSession.csrfToken(request);
        if (expected == null && "/api/auth/logout".equals(request.getServletPath())
                && request.getSession(false) == null) {
            chain.doFilter(request, response);
            return;
        }
        String supplied = request.getHeader(CSRF_HEADER);
        if (expected == null || supplied == null
                || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                        supplied.getBytes(StandardCharsets.UTF_8))
                || !sameOriginWhenProvided(request)) {
            writeCsrfError(response, 403, "CSRF validation failed.");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean isLogin(HttpServletRequest request) {
        return "POST".equalsIgnoreCase(request.getMethod())
                && LOGIN_PATH.equals(request.getServletPath());
    }

    private boolean isPublicRegistration(HttpServletRequest request) {
        return "POST".equalsIgnoreCase(request.getMethod())
                && "/api/members".equals(request.getServletPath());
    }

    private boolean isStateChanging(String method) {
        return "POST".equals(method) || "PUT".equals(method)
                || "PATCH".equals(method) || "DELETE".equals(method);
    }

    private boolean sameOriginWhenProvided(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin == null || origin.isBlank()) return true;
        try {
            URI uri = URI.create(origin);
            int originPort = uri.getPort() >= 0 ? uri.getPort()
                    : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
            int requestPort = request.getServerPort();
            String expectedScheme = request.isSecure() ? "https" : "http";
            return uri.getHost() != null
                    && expectedScheme.equalsIgnoreCase(uri.getScheme())
                    && uri.getHost().equalsIgnoreCase(request.getServerName())
                    && originPort == requestPort;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private void writeCsrfError(HttpServletResponse response, int status, String message)
            throws IOException {
        JsonUtil.writeJson(response, status, ApiResponse.error(message));
    }
}
