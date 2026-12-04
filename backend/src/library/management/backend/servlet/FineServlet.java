package library.management.backend.servlet;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import library.management.backend.auth.BackendAuthorizationService;
import library.management.backend.auth.BackendPrincipal;
import library.management.backend.dto.BusinessData.FineView;
import library.management.backend.exception.ApiException;
import library.management.backend.service.LibraryApiOperations;
import library.management.backend.util.JsonUtil;
import library.management.backend.util.RequestValidator;

/** Member-scoped fine listing and librarian fine collection/payment operations. */
public class FineServlet extends ScopedApiServlet {
    public FineServlet() { super(); }
    FineServlet(BackendAuthorizationService auth, LibraryApiOperations ops) { super(auth, ops); }
    @Override protected Set<String> allowedMethods() { return Set.of("GET", "POST"); }

    @Override protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (request.getServletPath().endsWith("/me")) {
            BackendPrincipal p = member(request);
            List<FineView> data = execute(p, () -> {
                String memberId = ownMemberId(request, p);
                return ops.fines(memberId).stream().map(FineView::from).toList();
            });
            writeSuccess(response, data);
            return;
        }
        BackendPrincipal p = librarian(request);
        List<FineView> data = execute(p, () -> ops.allFines().stream().map(FineView::from).toList());
        writeSuccess(response, data);
    }

    @Override protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        BackendPrincipal p = librarian(request);
        String path = request.getPathInfo();
        if (path == null || !path.matches("/\\d+/payments/?"))
            throw ApiException.badRequest("Payments use /api/fines/{id}/payments.");
        long id = pathId(path);
        PaymentRequest input = JsonUtil.readJson(request, PaymentRequest.class);
        if (input.amount() == null || !Double.isFinite(input.amount()) || input.amount() <= 0)
            throw ApiException.badRequest("Payment amount must be positive.");
        FineView result = execute(p, () -> {
            if (!ops.payFine(id, p.userId(), input.amount())) throw new ApiException(409, "Payment could not be recorded.");
            return FineView.from(ops.fine(id).orElseThrow(() -> new ApiException(404, "Fine was not found.")));
        });
        writeSuccess(response, result);
    }
    private record PaymentRequest(Double amount) { }
}
