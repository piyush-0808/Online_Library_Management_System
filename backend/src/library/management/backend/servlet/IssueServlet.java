package library.management.backend.servlet;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import library.management.backend.auth.BackendPrincipal;
import library.management.backend.dto.BusinessData.IssueView;
import library.management.backend.dto.BusinessData.ReturnView;
import library.management.backend.exception.ApiException;
import library.management.backend.service.LibraryApiOperations;
import library.management.backend.util.JsonUtil;
import library.management.backend.util.RequestValidator;
import library.management.backend.auth.BackendAuthorizationService;
import library.management.system.model.Issue;

/** Member-scoped issue history and librarian circulation operations. */
public class IssueServlet extends ScopedApiServlet {
    public IssueServlet() { super(); }
    IssueServlet(BackendAuthorizationService auth, LibraryApiOperations ops) { super(auth, ops); }
    @Override protected Set<String> allowedMethods() { return Set.of("GET", "POST"); }

    @Override protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String servletPath = request.getServletPath();
        String path = request.getPathInfo();
        if (servletPath.endsWith("/me")) {
            BackendPrincipal p = member(request);
            List<IssueView> data = execute(p, () -> {
                String id = ownMemberId(request, p);
                List<Issue> records = "/history".equals(path)
                        ? ops.issueHistory(id) : "/issues".equals(path) ? ops.activeIssues(id) : null;
                if (records == null) throw ApiException.badRequest("Unknown member issue route.");
                return records.stream().map(IssueView::from).toList();
            });
            writeSuccess(response, data);
            return;
        }
        BackendPrincipal p = librarian(request);
        String memberId = request.getParameter("memberId");
        List<IssueView> data = execute(p, () -> (memberId == null || memberId.isBlank()
                ? ops.allActiveIssues() : ops.issueHistory(memberId.trim()))
                .stream().map(IssueView::from).toList());
        writeSuccess(response, data);
    }

    @Override protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String path = request.getPathInfo();
        BackendPrincipal p = librarian(request);
        if (path != null && !path.isBlank() && !"/".equals(path)) {
            if (!path.matches("/\\d+/return/?")) throw ApiException.badRequest("Invalid issue return path.");
            long issueId = pathId(path);
            ReturnView result = execute(p, () -> ReturnView.from(ops.returnBook(issueId, p.userId())));
            writeSuccess(response, result);
            return;
        }
        IssueRequest input = JsonUtil.readJson(request, IssueRequest.class);
        String memberId = RequestValidator.requiredString("Member ID", input.memberId());
        long bookId = RequestValidator.positiveId("Book ID", input.bookId());
        if (input.loanDays() != null && input.loanDays() <= 0)
            throw ApiException.badRequest("Loan days must be positive.");
        IssueView created = execute(p, () -> IssueView.from(
                ops.issueBook(memberId, bookId, p.userId(), input.loanDays())));
        writeSuccess(response, HttpServletResponse.SC_CREATED, created);
    }
    private record IssueRequest(String memberId, String bookId, Integer loanDays) { }
}
