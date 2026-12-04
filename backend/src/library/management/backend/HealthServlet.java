package library.management.backend;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import library.management.backend.servlet.ApiServlet;

/** Minimal readiness endpoint; it deliberately does not connect to MySQL. */
public final class HealthServlet extends ApiServlet {
    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        writeSuccess(response, Map.of(
                "status", "ok",
                "service", "Library Management Backend"));
    }
}
