package library.management.backend.servlet;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import library.management.backend.auth.BackendAuthorizationService;
import library.management.backend.auth.BackendPrincipal;
import library.management.backend.auth.BackendSession;
import library.management.backend.dto.BookData;
import library.management.backend.dto.BookRequest;
import library.management.backend.exception.ApiException;
import library.management.backend.service.BookOperations;
import library.management.backend.service.ServiceBookOperations;
import library.management.backend.util.JsonUtil;
import library.management.backend.util.RequestValidator;
import library.management.system.exception.DatabaseException;
import library.management.system.exception.DuplicateRecordException;
import library.management.system.exception.InvalidInputException;
import library.management.system.exception.LibraryException;
import library.management.system.item.Book;
import library.management.system.item.LibraryItem;
import library.management.system.item.ReferenceBook;
import library.management.system.model.ItemCategory;
import library.management.system.service.AuthorizationService;

/** Authenticated catalogue and librarian-only book management API. */
public class BookServlet extends ApiServlet {
    private final BackendAuthorizationService authorization;
    private final BookOperations injectedBooks;
    private volatile BookOperations defaultBooks;

    public BookServlet() {
        this(null, new BackendAuthorizationService());
    }

    BookServlet(BookOperations books, BackendAuthorizationService authorization) {
        this.injectedBooks = books;
        this.authorization = authorization;
    }

    @Override
    protected Set<String> allowedMethods() {
        return Set.of("GET", "POST", "PUT", "DELETE");
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        authorization.requireActiveUser(request);
        String path = request.getPathInfo();
        if (path == null || path.isEmpty() || "/".equals(path)) {
            List<BookData> data = execute(() -> books().search(request.getParameter("q"))
                    .stream().map(BookData::from).toList());
            writeSuccess(response, data);
            return;
        }
        int id = parsePathId(path);
        Optional<BookData> book = execute(() -> books().findById(id).map(BookData::from));
        if (book.isEmpty()) throw new ApiException(404, "Book was not found.");
        writeSuccess(response, book.get());
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        authorization.requireLibrarian(request);
        BookRequest input = JsonUtil.readJson(request, BookRequest.class);
        ValidBook valid = validate(input);
        BookData created = librarianOperation(request, () -> {
            LibraryItem item = "REFERENCE_BOOK".equals(valid.itemType)
                    ? books().addReferenceBook(valid.isbn, valid.title, valid.author,
                            valid.category, valid.publicationYear, valid.totalCopies,
                            valid.publisher, valid.description)
                    : books().addBook(valid.isbn, valid.title, valid.author,
                            valid.category, valid.publicationYear, valid.totalCopies,
                            valid.publisher, valid.description);
            return BookData.from(item);
        });
        writeSuccess(response, HttpServletResponse.SC_CREATED, created);
    }

    @Override
    protected void doPut(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        authorization.requireLibrarian(request);
        int id = parsePathId(request.getPathInfo());
        ValidBook valid = validate(JsonUtil.readJson(request, BookRequest.class));
        BookData updated = librarianOperation(request, () -> {
            LibraryItem existing = books().findById(id)
                    .orElseThrow(() -> new ApiException(404, "Book was not found."));
            int currentlyIssued = existing.getTotalCopies() - existing.getAvailableCopies();
            if (valid.totalCopies < currentlyIssued) {
                throw ApiException.badRequest(
                        "Total copies cannot be less than copies currently issued.");
            }
            boolean reference = "REFERENCE_BOOK".equals(valid.itemType);
            if ((existing instanceof ReferenceBook) != reference && currentlyIssued > 0) {
                throw ApiException.badRequest(
                        "Item type cannot change while copies are issued.");
            }
            ItemCategory category = parseCategory(valid.category);
            LibraryItem candidate = reference
                    ? new ReferenceBook(id, valid.title, valid.author, valid.isbn,
                            category, valid.totalCopies, valid.totalCopies - currentlyIssued)
                    : new Book(id, valid.title, valid.author, valid.isbn,
                            category, valid.totalCopies, valid.totalCopies - currentlyIssued);
            candidate.setPublisher(valid.publisher);
            candidate.setPublicationYear(valid.publicationYear);
            candidate.setDescription(valid.description);
            if (!books().update(candidate)) {
                throw new ApiException(404, "Book was not found.");
            }
            return BookData.from(books().findById(id)
                    .orElseThrow(() -> new ApiException(404, "Book was not found.")));
        });
        writeSuccess(response, updated);
    }

    @Override
    protected void doDelete(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        authorization.requireLibrarian(request);
        int id = parsePathId(request.getPathInfo());
        librarianOperation(request, () -> {
            if (!books().delete(id)) throw new ApiException(404, "Book was not found.");
            return Boolean.TRUE;
        });
        writeSuccess(response, Map.of("deleted", true));
    }

    private <T> T librarianOperation(HttpServletRequest request,
            AuthorizationService.AuthenticatedWork<T> work) {
        authorization.requireLibrarian(request);
        BackendPrincipal principal = BackendSession.principal(request);
        if (principal == null) throw new ApiException(401, "Authentication is required.");
        try {
            return withPrincipalScope(principal, work);
        } catch (ApiException exception) {
            throw exception;
        } catch (DuplicateRecordException exception) {
            throw new ApiException(409, exception.getMessage());
        } catch (InvalidInputException exception) {
            throw ApiException.badRequest(exception.getMessage());
        } catch (DatabaseException exception) {
            throw new ApiException(503, "Book data could not be accessed.");
        } catch (LibraryException exception) {
            throw new ApiException(500, "Book operation could not be completed.");
        }
    }

    <T> T withPrincipalScope(BackendPrincipal principal,
            AuthorizationService.AuthenticatedWork<T> work)
            throws LibraryException {
        return AuthorizationService.withAuthenticatedPrincipal(
                principal.userId(), principal.role(), work);
    }

    private <T> T execute(AuthorizationService.AuthenticatedWork<T> work) {
        try {
            // Read operations have already required an active HTTP principal.
            return work.run();
        } catch (ApiException exception) {
            throw exception;
        } catch (DatabaseException exception) {
            throw new ApiException(503, "Book data could not be accessed.");
        } catch (LibraryException exception) {
            throw new ApiException(500, "Book operation could not be completed.");
        }
    }

    private BookOperations books() {
        if (injectedBooks != null) return injectedBooks;
        BookOperations result = defaultBooks;
        if (result == null) {
            synchronized (this) {
                result = defaultBooks;
                if (result == null) defaultBooks = result = new ServiceBookOperations();
            }
        }
        return result;
    }

    private int parsePathId(String path) {
        if (path == null || !path.matches("/[^/]+")) {
            throw ApiException.badRequest("A valid book ID is required in the path.");
        }
        long id = RequestValidator.positiveId("Book ID", path.substring(1));
        if (id > Integer.MAX_VALUE) {
            throw ApiException.badRequest("Book ID is outside the supported range.");
        }
        return (int) id;
    }

    private ValidBook validate(BookRequest request) {
        String isbn = RequestValidator.requiredString("ISBN", request.isbn());
        String title = RequestValidator.requiredString("Title", request.title());
        String author = RequestValidator.requiredString("Author", request.author());
        String category = RequestValidator.requiredString("Category", request.category());
        if (request.publicationYear() == null || request.publicationYear() <= 0) {
            throw ApiException.badRequest("Publication year must be positive.");
        }
        if (request.totalCopies() == null || request.totalCopies() <= 0) {
            throw ApiException.badRequest("Total copies must be greater than zero.");
        }
        String itemType = RequestValidator.requiredString("Item type", request.itemType())
                .toUpperCase(Locale.ROOT);
        if (!"BOOK".equals(itemType) && !"REFERENCE_BOOK".equals(itemType)) {
            throw ApiException.badRequest("Item type is invalid.");
        }
        return new ValidBook(isbn, title, author, category, request.publicationYear(),
                request.totalCopies(), itemType,
                request.publisher() == null ? "" : request.publisher().trim(),
                request.description() == null ? "" : request.description().trim());
    }

    private ItemCategory parseCategory(String value) {
        String normalized = value.trim().toUpperCase(Locale.ROOT)
                .replace(' ', '_').replace('-', '_');
        try {
            return ItemCategory.valueOf(normalized);
        } catch (IllegalArgumentException exception) {
            throw ApiException.badRequest("Invalid item category.");
        }
    }

    private record ValidBook(String isbn, String title, String author, String category,
            int publicationYear, int totalCopies, String itemType,
            String publisher, String description) { }
}
