package library.management.backend.servlet;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import library.management.backend.auth.BackendSession;

/** Idempotent logout for the calling HTTP session only. */
public final class LogoutServlet extends ApiServlet {
    @Override
    protected Set<String> allowedMethods() {
        return Set.of("POST");
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        BackendSession.invalidate(request);
        writeSuccess(response, Map.of("loggedOut", true));
    }
}
