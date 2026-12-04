package library.management.backend.servlet;

import jakarta.servlet.http.HttpServletRequest;
import library.management.backend.auth.BackendAuthorizationService;
import library.management.backend.auth.BackendPrincipal;
import library.management.backend.auth.BackendSession;
import library.management.backend.exception.ApiException;
import library.management.backend.service.LibraryApiOperations;
import library.management.system.exception.DatabaseException;
import library.management.system.exception.DuplicateRecordException;
import library.management.system.exception.BookNotAvailableException;
import library.management.system.exception.BorrowLimitExceededException;
import library.management.system.exception.FinePendingException;
import library.management.system.exception.LibraryException;
import library.management.system.exception.MemberBlockedException;
import library.management.system.exception.ItemNotBorrowableException;
import library.management.system.exception.InvalidInputException;
import library.management.system.service.AuthorizationService;
import library.management.system.model.Role;

/** Shared request-principal bridge and safe domain error mapping for API servlets. */
abstract class ScopedApiServlet extends ApiServlet {
    protected final BackendAuthorizationService auth;
    protected final LibraryApiOperations ops;

    ScopedApiServlet() { this(new BackendAuthorizationService(), new library.management.backend.service.ServiceLibraryApiOperations()); }
    ScopedApiServlet(BackendAuthorizationService auth, LibraryApiOperations ops) {
        this.auth = auth; this.ops = ops;
    }

    protected final BackendPrincipal principal(HttpServletRequest request) {
        auth.requireActiveUser(request);
        BackendPrincipal value = BackendSession.principal(request);
        if (value == null) throw new ApiException(401, "Authentication is required.");
        return value;
    }
    protected final BackendPrincipal librarian(HttpServletRequest request) {
        auth.requireLibrarian(request);
        return principal(request);
    }
    protected final BackendPrincipal member(HttpServletRequest request) {
        auth.requireMember(request);
        return principal(request);
    }
    protected final String ownMemberId(HttpServletRequest request, BackendPrincipal p) {
        return execute(p, () -> ops.memberForUser(p.userId())
                .orElseThrow(() -> new ApiException(403, "An active member profile is required."))
                .getMemberId());
    }
    protected <T> T withPrincipalScope(BackendPrincipal p, AuthorizationService.AuthenticatedWork<T> work)
            throws LibraryException {
        return AuthorizationService.withAuthenticatedPrincipal(p.userId(), p.role(), work);
    }
    protected final <T> T execute(BackendPrincipal p, AuthorizationService.AuthenticatedWork<T> work) {
        try { return withPrincipalScope(p, work); }
        catch (ApiException e) { throw e; }
        catch (DuplicateRecordException e) { throw new ApiException(409, e.getMessage()); }
        catch (MemberBlockedException e) { throw new ApiException(403, e.getMessage()); }
        catch (FinePendingException e) { throw new ApiException(403, e.getMessage()); }
        catch (BookNotAvailableException | BorrowLimitExceededException | ItemNotBorrowableException e) { throw new ApiException(409, e.getMessage()); }
        catch (DatabaseException e) { throw new ApiException(503, "Data could not be accessed."); }
        catch (InvalidInputException e) { throw invalidInput(e); }
        catch (LibraryException e) { throw new ApiException(400, e.getMessage()); }
    }
    protected final <T> T call(AuthorizationService.AuthenticatedWork<T> work) {
        try { return work.run(); }
        catch (ApiException e) { throw e; }
        catch (DatabaseException e) { throw new ApiException(503, "Data could not be accessed."); }
        catch (InvalidInputException e) { throw invalidInput(e); }
        catch (LibraryException e) { throw new ApiException(400, e.getMessage()); }
    }
    private static ApiException invalidInput(InvalidInputException exception) {
        String message = exception.getMessage() == null ? "Invalid request." : exception.getMessage();
        return new ApiException(message.toLowerCase(java.util.Locale.ROOT).contains("not found") ? 404 : 400, message);
    }
    protected final long pathId(String path) {
        if (path == null || !path.matches("/\\d+(?:/(?:return|payments))?/?"))
            throw ApiException.badRequest("A valid numeric ID is required in the path.");
        String digits = path.substring(1).split("/", 2)[0];
        return library.management.backend.util.RequestValidator.positiveId("ID", digits);
    }
}
