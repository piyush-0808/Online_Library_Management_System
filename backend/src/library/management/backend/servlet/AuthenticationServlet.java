package library.management.backend.servlet;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Set;
import library.management.backend.auth.BackendSession;
import library.management.backend.auth.CredentialVerifier;
import library.management.backend.dto.LoginData;
import library.management.backend.dto.LoginRequest;
import library.management.backend.dto.SafeUser;
import library.management.backend.exception.ApiException;
import library.management.backend.util.JsonUtil;
import library.management.backend.util.RequestValidator;
import library.management.system.exception.AuthenticationException;
import library.management.system.exception.DatabaseException;
import library.management.system.model.User;
import library.management.system.service.AuthenticationService;

/** Login endpoint that creates a principal only in this HTTP session. */
public final class AuthenticationServlet extends ApiServlet {
    private final CredentialVerifier verifier;

    public AuthenticationServlet() {
        this.verifier = null;
    }

    AuthenticationServlet(CredentialVerifier verifier) {
        this.verifier = verifier;
    }

    @Override
    protected Set<String> allowedMethods() {
        return Set.of("POST");
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        LoginRequest login = JsonUtil.readJson(request, LoginRequest.class);
        String username = RequestValidator.requiredString("Username", login.username());
        if (login.password() == null || login.password().isEmpty()) {
            throw ApiException.badRequest("Password is required.");
        }
        char[] password = login.password().toCharArray();
        User user;
        try {
            user = credentialVerifier().verify(username, RequestValidator.requiredPassword(password));
        } catch (AuthenticationException exception) {
            throw new ApiException(401, "Invalid username or password.");
        } catch (DatabaseException exception) {
            logDatabaseFailure(exception);
            throw new ApiException(503, "Authentication is temporarily unavailable.");
        } finally {
            Arrays.fill(password, '\0');
        }

        BackendSession.LoginSession session = BackendSession.establish(request, user);
        writeSuccess(response, new LoginData(SafeUser.from(user), session.csrfToken()));
    }

    private CredentialVerifier credentialVerifier() {
        if (verifier != null) return verifier;
        return new AuthenticationService()::verifyCredentials;
    }

    /** Log diagnostic type/state only; exception messages can contain SQL or configuration details. */
    private void logDatabaseFailure(DatabaseException exception) {
        if (getServletContext() == null) return;
        Throwable cause = exception;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String diagnostic = "Authentication data store unavailable; causeType="
                + cause.getClass().getSimpleName();
        if (cause instanceof SQLException sqlException && sqlException.getSQLState() != null) {
            diagnostic += "; sqlState=" + sqlException.getSQLState()
                    + "; errorCode=" + sqlException.getErrorCode()
                    + "; category=" + safeSqlCategory(sqlException.getMessage());
        }
        getServletContext().log(diagnostic);
    }

    private String safeSqlCategory(String message) {
        if (message == null) return "sql_exception";
        String lower = message.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("no suitable driver")) return "jdbc_driver_not_registered";
        if (lower.contains("access denied")) return "mysql_access_denied";
        if (lower.contains("communications link failure")) return "mysql_communication_failure";
        if (lower.contains("connection timed out")) return "mysql_connection_timeout";
        return "sql_exception";
    }
}
