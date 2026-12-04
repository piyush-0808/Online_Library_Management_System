package library.management.backend.servlet;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import library.management.backend.auth.BackendAuthorizationService;
import library.management.backend.auth.BackendPrincipal;
import library.management.backend.dto.BusinessData.ReportView;
import library.management.backend.exception.ApiException;
import library.management.backend.service.LibraryApiOperations;

/** Librarian-only dashboard, circulation, and fine reports. */
public class ReportServlet extends ScopedApiServlet {
    public ReportServlet() { super(); }
    ReportServlet(BackendAuthorizationService auth, LibraryApiOperations ops) { super(auth, ops); }
    @Override protected Set<String> allowedMethods() { return Set.of("GET"); }

    @Override protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        BackendPrincipal p = librarian(request);
        String path = request.getPathInfo();
        if ("/dashboard".equals(path)) {
            writeSuccess(response, execute(p, ops::dashboard));
        } else if ("/circulation".equals(path)) {
            String requested = request.getParameter("status");
            final String status = requested == null || requested.isBlank() ? "CURRENTLY_ISSUED" : requested;
            if (!Set.of("CURRENTLY_ISSUED", "OVERDUE").contains(status))
                throw ApiException.badRequest("Report status is invalid.");
            String search = request.getParameter("q");
            writeSuccess(response, execute(p, () -> ReportView.from(ops.report(status, "", search))));
        } else if ("/fines".equals(path)) {
            String requested = request.getParameter("status");
            final String status = requested == null || requested.isBlank() ? "ALL" : requested;
            if (!Set.of("ALL", "UNPAID", "PAID").contains(status))
                throw ApiException.badRequest("Fine report status is invalid.");
            String search = request.getParameter("q");
            writeSuccess(response, execute(p, () -> ReportView.from(ops.report("FINE_COLLECTION", status, search))));
        } else {
            throw new ApiException(404, "Report endpoint was not found.");
        }
    }
}
