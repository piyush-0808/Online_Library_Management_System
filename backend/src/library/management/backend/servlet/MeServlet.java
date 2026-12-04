package library.management.backend.servlet;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import library.management.backend.auth.BackendAuthorizationService;
import library.management.backend.auth.BackendSession;
import library.management.backend.dto.LoginData;
import library.management.backend.dto.BusinessData.MemberView;
import library.management.backend.dto.SafeUser;
import library.management.backend.dto.ApiResponse;
import library.management.backend.exception.ApiException;
import library.management.backend.util.JsonUtil;
import library.management.backend.util.RequestValidator;
import library.management.system.exception.DatabaseException;
import library.management.system.exception.InvalidInputException;
import library.management.system.exception.LibraryException;
import library.management.system.service.AuthorizationService;
import library.management.system.service.UserService;
import library.management.system.service.MemberService;

/** Returns the current account associated with this HTTP session. */
public final class MeServlet extends ApiServlet {
    private final BackendAuthorizationService authorization;
    private volatile UserService users;
    private volatile MemberService members;

    public MeServlet() {
        this(new BackendAuthorizationService());
    }

    MeServlet(BackendAuthorizationService authorization) {
        this.authorization = authorization;
    }

    @Override protected Set<String> allowedMethods() { return Set.of("GET", "PUT", "PATCH"); }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        var user = authorization.requireActiveUser(request);
        var principal = BackendSession.principal(request);
        MemberView member = null;
        if (principal != null && principal.role() == library.management.system.model.Role.MEMBER) {
            try {
                var profile = AuthorizationService.withAuthenticatedPrincipal(
                        principal.userId(), principal.role(), () -> members().findByUserId(principal.userId()));
                member = profile.map(MemberView::from).orElse(null);
            } catch (DatabaseException | InvalidInputException e) {
                throw new ApiException(503, "The member profile is unavailable.");
            } catch (LibraryException e) {
                throw new ApiException(503, "The member profile is unavailable.");
            }
        }
        writeSuccess(response, new CurrentUserData(
                SafeUser.from(user), BackendSession.csrfToken(request), member));
    }

    @Override protected void doPut(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        var principal = BackendSession.principal(request);
        authorization.requireActiveUser(request);
        if (principal == null) throw new ApiException(401, "Authentication is required.");
        ProfileRequest input = JsonUtil.readJson(request, ProfileRequest.class);
        try {
            AuthorizationService.withAuthenticatedPrincipal(principal.userId(), principal.role(), () -> {
                boolean updated = users().updateProfile(principal.userId(),
                        RequestValidator.requiredString("Full name", input.fullName()),
                        RequestValidator.validEmail(input.email()),
                        RequestValidator.requiredString("Phone", input.phone()));
                if (!updated) throw new InvalidInputException("Profile could not be updated.");
                return null;
            });
            var user = authorization.requireActiveUser(request);
            writeSuccess(response, SafeUser.from(user));
        } catch (DatabaseException e) {
            throw new ApiException(503, "Profile could not be updated.");
        } catch (InvalidInputException e) {
            throw ApiException.badRequest(e.getMessage());
        } catch (LibraryException e) {
            throw new ApiException(500, "Profile could not be updated.");
        }
    }

    @Override protected void doPatch(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        var principal = BackendSession.principal(request);
        authorization.requireActiveUser(request);
        if (principal == null) throw new ApiException(401, "Authentication is required.");
        PasswordRequest input = JsonUtil.readJson(request, PasswordRequest.class);
        if (input.currentPassword() == null || input.currentPassword().isEmpty()
                || input.newPassword() == null || input.newPassword().isEmpty())
            throw ApiException.badRequest("Current and new passwords are required.");
        try {
            boolean changed = AuthorizationService.withAuthenticatedPrincipal(
                    principal.userId(), principal.role(), () -> users().changePassword(
                            principal.userId(), input.currentPassword(), input.newPassword()));
            if (!changed) throw ApiException.badRequest("Password could not be changed.");
            writeSuccess(response, new ApiResponse<>(true, "Password changed.", null));
        } catch (DatabaseException e) {
            throw new ApiException(503, "Password could not be changed.");
        } catch (InvalidInputException e) {
            throw ApiException.badRequest(e.getMessage());
        } catch (LibraryException e) {
            throw new ApiException(500, "Password could not be changed.");
        }
    }

    private record ProfileRequest(String fullName, String email, String phone) { }
    private record PasswordRequest(String currentPassword, String newPassword) { }
    private record CurrentUserData(SafeUser user, String csrfToken, MemberView member) { }

    private UserService users() {
        UserService service = users;
        if (service == null) synchronized (this) { if (users == null) users = new UserService(); service = users; }
        return service;
    }
    private MemberService members() {
        MemberService service = members;
        if (service == null) synchronized (this) { if (members == null) members = new MemberService(); service = members; }
        return service;
    }
}
