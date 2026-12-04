package library.management.backend.servlet;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import library.management.backend.auth.BackendAuthorizationService;
import library.management.backend.auth.BackendPrincipal;
import library.management.backend.dto.ApiResponse;
import library.management.backend.dto.BusinessData.MemberView;
import library.management.backend.exception.ApiException;
import library.management.backend.service.LibraryApiOperations;
import library.management.backend.util.JsonUtil;
import library.management.backend.util.RequestValidator;
import library.management.system.exception.LibraryException;
import library.management.system.model.MemberStatus;
import library.management.system.model.MemberType;

/** Member registration, self profile, and librarian member administration. */
public class MemberServlet extends ScopedApiServlet {
    public MemberServlet() { super(); }
    MemberServlet(BackendAuthorizationService auth, LibraryApiOperations ops) { super(auth, ops); }
    @Override protected Set<String> allowedMethods() { return Set.of("GET", "POST", "PUT", "PATCH"); }

    @Override protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String path = request.getPathInfo();
        if (path == null || path.isBlank() || "/".equals(path)) {
            BackendPrincipal p = librarian(request);
            List<MemberView> data = execute(p, () -> ops.members().stream().map(MemberView::from).toList());
            writeSuccess(response, data);
            return;
        }
        String id = memberPath(path);
        BackendPrincipal p = principal(request);
        auth.requireMemberOwnership(request, id);
        MemberView member = execute(p, () -> ops.member(id).map(MemberView::from)
                .orElseThrow(() -> new ApiException(404, "Member was not found.")));
        writeSuccess(response, member);
    }

    /** Public self-registration creates a PENDING member through MemberService. */
    @Override protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (request.getPathInfo() != null && !"/".equals(request.getPathInfo()))
            throw ApiException.badRequest("Member registration uses /api/members.");
        Registration input = JsonUtil.readJson(request, Registration.class);
        String username = RequestValidator.requiredString("Username", input.username());
        String password = input.password();
        if (password == null || password.isBlank())
            throw ApiException.badRequest("Password is required.");
        String name = RequestValidator.requiredString("Full name", input.fullName());
        String email = RequestValidator.validEmail(input.email());
        String phone = RequestValidator.requiredString("Phone", input.phone());
        MemberType type = enumValue(MemberType.class, input.memberType(), "Member type");
        var member = call(() -> ops.register(username, password, name, email, phone, type,
                RequestValidator.requiredString("Department", input.department())));
        writeSuccess(response, HttpServletResponse.SC_CREATED, MemberView.from(member));
    }

    @Override protected void doPut(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String id = memberPath(request.getPathInfo());
        BackendPrincipal p = principal(request);
        auth.requireMemberOwnership(request, id);
        Profile input = JsonUtil.readJson(request, Profile.class);
        boolean updated = execute(p, () -> ops.updateMember(id,
                RequestValidator.requiredString("Full name", input.fullName()),
                RequestValidator.validEmail(input.email()),
                RequestValidator.requiredString("Phone", input.phone()),
                RequestValidator.requiredString("Department", input.department())));
        if (!updated) throw new ApiException(404, "Member was not found.");
        MemberView result = execute(p, () -> ops.member(id).map(MemberView::from)
                .orElseThrow(() -> new ApiException(404, "Member was not found.")));
        writeSuccess(response, result);
    }

    @Override protected void doPatch(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String path = request.getPathInfo();
        if (path == null || !path.matches("/[^/]+/status/?"))
            throw ApiException.badRequest("Status updates use /api/members/{id}/status.");
        String id = memberPath(path.substring(0, path.lastIndexOf("/status")));
        BackendPrincipal p = librarian(request);
        StatusChange input = JsonUtil.readJson(request, StatusChange.class);
        String requestedStatus = RequestValidator.requiredString("Status", input.status())
                .toUpperCase(Locale.ROOT);
        if ("REJECTED".equals(requestedStatus)) {
            execute(p, () -> { ops.rejectMember(id); return Boolean.TRUE; });
            writeSuccess(response, new ApiResponse<>(true, "Member registration rejected.", null));
            return;
        }
        MemberStatus status = enumValue(MemberStatus.class, requestedStatus, "Status");
        boolean updated = execute(p, () -> ops.updateMemberStatus(id, status));
        if (!updated) throw new ApiException(404, "Member was not found.");
        writeSuccess(response, new ApiResponse<>(true, "Member status updated.", null));
    }

    private static String memberPath(String path) {
        if (path == null || !path.matches("/[^/]+/?"))
            throw ApiException.badRequest("A valid member ID is required in the path.");
        return RequestValidator.requiredString("Member ID", path.substring(1).replaceAll("/$", ""));
    }
    private static <E extends Enum<E>> E enumValue(Class<E> type, String value, String field) {
        try { return Enum.valueOf(type, RequestValidator.requiredString(field, value).toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException ex) { throw ApiException.badRequest(field + " is invalid."); }
    }
    private record Registration(String username, String password, String fullName,
            String email, String phone, String memberType, String department) { }
    private record Profile(String fullName, String email, String phone, String department) { }
    private record StatusChange(String status) { }
}
