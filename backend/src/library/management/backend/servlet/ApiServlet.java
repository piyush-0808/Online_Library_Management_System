package library.management.backend.servlet;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import library.management.backend.dto.ApiResponse;
import library.management.backend.exception.ApiException;
import library.management.backend.util.JsonUtil;

/** Base class for JSON API endpoints with safe, consistent HTTP error responses. */
public abstract class ApiServlet extends HttpServlet {
    protected Set<String> allowedMethods() {
        return Set.of("GET");
    }

    @Override
    protected final void service(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        if (!allowedMethods().contains(request.getMethod())) {
            writeError(response, ApiException.methodNotAllowed());
            return;
        }
        try {
            if ("PATCH".equalsIgnoreCase(request.getMethod())) {
                doPatch(request, response);
            } else {
                super.service(request, response);
            }
        } catch (ApiException exception) {
            if (!response.isCommitted()) writeError(response, exception);
        } catch (IOException | RuntimeException | ServletException exception) {
            // Avoid logging exception messages, which may contain SQL or configuration details.
            try {
                if (getServletContext() != null) {
                    getServletContext().log("Unhandled API exception type: "
                            + exception.getClass().getSimpleName());
                }
            } catch (IllegalStateException ignored) {
                // Unit tests may invoke a servlet before container initialization.
            }
            if (!response.isCommitted()) {
                JsonUtil.writeJson(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                        ApiResponse.error("An unexpected server error occurred."));
            }
        }
    }

    /** HttpServlet does not dispatch PATCH, so APIs opt in through this hook. */
    protected void doPatch(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        writeError(response, ApiException.methodNotAllowed());
    }

    protected final void writeSuccess(HttpServletResponse response, Object data)
            throws IOException {
        writeSuccess(response, HttpServletResponse.SC_OK, data);
    }

    protected final void writeSuccess(
            HttpServletResponse response, int statusCode, Object data)
            throws IOException {
        JsonUtil.writeJson(response, statusCode, ApiResponse.success(data));
    }

    private void writeError(HttpServletResponse response, ApiException exception)
            throws IOException {
        JsonUtil.writeJson(response, exception.statusCode(),
                ApiResponse.error(exception.getMessage()));
    }
}
