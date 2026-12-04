package library.management.backend.servlet;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import library.management.backend.auth.BackendAuthorizationService;
import library.management.backend.auth.BackendPrincipal;
import library.management.backend.dto.BusinessData.ReservationView;
import library.management.backend.exception.ApiException;
import library.management.backend.service.LibraryApiOperations;
import library.management.backend.util.JsonUtil;
import library.management.backend.util.RequestValidator;

/** Member reservation views and creation, plus owner/librarian cancellation. */
public class ReservationServlet extends ScopedApiServlet {
    public ReservationServlet() { super(); }
    ReservationServlet(BackendAuthorizationService auth, LibraryApiOperations ops) { super(auth, ops); }
    @Override protected Set<String> allowedMethods() { return Set.of("GET", "POST", "DELETE"); }

    @Override protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if ("/api/reservations".equals(request.getServletPath())) {
            BackendPrincipal p = librarian(request);
            List<ReservationView> data = execute(p, () -> ops.reservations(null)
                    .stream().map(ReservationView::from).toList());
            writeSuccess(response, data);
            return;
        }
        BackendPrincipal p = member(request);
        List<ReservationView> data = execute(p, () -> {
            String id = ownMemberId(request, p);
            return ops.reservations(id).stream().map(ReservationView::from).toList();
        });
        writeSuccess(response, data);
    }

    @Override protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        BackendPrincipal p = member(request);
        ReserveRequest input = JsonUtil.readJson(request, ReserveRequest.class);
        long bookId = RequestValidator.positiveId("Book ID", input.bookId());
        ReservationView result = execute(p, () -> {
            String id = ownMemberId(request, p);
            return ReservationView.from(ops.reserve(id, bookId));
        });
        writeSuccess(response, HttpServletResponse.SC_CREATED, result);
    }

    @Override protected void doDelete(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String path = request.getPathInfo();
        if (path == null || !path.matches("/\\d+/?"))
            throw ApiException.badRequest("A reservation ID is required in the path.");
        long id = pathId(path);
        BackendPrincipal p = principal(request);
        if (p.role() == library.management.system.model.Role.LIBRARIAN) {
            execute(p, () -> {
                if (ops.reservation(id).isEmpty()) throw new ApiException(404, "Reservation was not found.");
                if (!ops.cancelReservationByLibrarian(id)) throw new ApiException(409, "Reservation could not be cancelled.");
                return Boolean.TRUE;
            });
        } else {
            auth.requireMember(request);
            execute(p, () -> {
                var reservation = ops.reservation(id).orElseThrow(() -> new ApiException(404, "Reservation was not found."));
                String memberId = ownMemberId(request, p);
                if (!memberId.equals(reservation.getMemberId())) throw new ApiException(403, "You cannot cancel another member's reservation.");
                if (!ops.cancelReservation(id, memberId)) throw new ApiException(409, "Reservation could not be cancelled.");
                return Boolean.TRUE;
            });
        }
        writeSuccess(response, java.util.Map.of("cancelled", true));
    }
    private record ReserveRequest(String bookId) { }
}
