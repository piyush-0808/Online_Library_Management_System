package library.management.backend.servlet;

import com.google.gson.Gson;
import java.io.PrintWriter;
import java.io.BufferedReader;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import jakarta.servlet.Servlet;
import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import library.management.backend.auth.AccountRepository;
import library.management.backend.auth.BackendAuthorizationService;
import library.management.backend.auth.BackendPrincipal;
import library.management.backend.auth.BackendSession;
import library.management.backend.auth.CredentialVerifier;
import library.management.backend.dto.BookData;
import library.management.backend.dto.ApiResponse;
import library.management.backend.dto.SafeUser;
import library.management.backend.exception.ApiException;
import library.management.backend.filter.CsrfFilter;
import library.management.backend.service.BookOperations;
import library.management.backend.util.JsonUtil;
import library.management.system.exception.AuthenticationException;
import library.management.system.exception.LibraryException;
import library.management.system.item.Book;
import library.management.system.item.LibraryItem;
import library.management.system.member.Member;
import library.management.system.member.StudentMember;
import library.management.system.model.ItemCategory;
import library.management.system.model.MemberStatus;
import library.management.system.model.Role;
import library.management.system.model.User;
import library.management.system.service.AuthenticatedSession;
import library.management.system.service.AuthorizationContext;
import library.management.system.util.PasswordUtil;

/** Dependency-free backend security regression harness. */
public final class SecurityTests {
    private static int passed;
    private static int failed;

    private SecurityTests() { }

    public static void main(String[] args) throws Exception {
        test("valid librarian login", () -> login(Role.LIBRARIAN, MemberStatus.ACTIVE,
                "admin", "admin-pass", "admin-pass", null).response.status == 200);
        test("valid member login", () -> login(Role.MEMBER, MemberStatus.ACTIVE,
                "student", "student-pass", "student-pass", null).response.status == 200);
        test("invalid credentials are generic 401", () -> {
            LoginFixture fixture = login(Role.LIBRARIAN, MemberStatus.ACTIVE,
                    "admin", "admin-pass", "wrong", null);
            return fixture.response.status == 401
                    && fixture.response.body().contains("Invalid username or password")
                    && !fixture.response.body().contains("hash");
        });
        test("inactive account login rejected", () ->
                login(Role.MEMBER, MemberStatus.BLOCKED, "blocked", "blocked-pass",
                        "blocked-pass", null).response.status == 401);
        test("two users receive independent sessions", () -> {
            LoginFixture first = login(Role.LIBRARIAN, MemberStatus.ACTIVE,
                    "admin", "admin-pass", "admin-pass", null);
            LoginFixture second = login(Role.MEMBER, MemberStatus.ACTIVE,
                    "student", "student-pass", "student-pass", null);
            return BackendSession.principal(first.request.proxy).userId() == 11
                    && BackendSession.principal(second.request.proxy).userId() == 22
                    && first.session() != second.session()
                    && !BackendSession.csrfToken(first.request.proxy)
                            .equals(BackendSession.csrfToken(second.request.proxy));
        });
        test("logout affects only its own session", () -> {
            LoginFixture first = login(Role.LIBRARIAN, MemberStatus.ACTIVE,
                    "admin", "admin-pass", "admin-pass", null);
            LoginFixture second = login(Role.MEMBER, MemberStatus.ACTIVE,
                    "student", "student-pass", "student-pass", null);
            LogoutServlet logout = new LogoutServlet();
            initialize(logout);
            logout.service(first.request.proxy, first.response.proxy);
            return first.session().invalidated
                    && BackendSession.principal(second.request.proxy).userId() == 22;
        });
        test("login rotates an existing session", () -> {
            SessionState old = new SessionState();
            RequestState request = new RequestState("POST", "/api/auth/login",
                    "application/json", "{\"username\":\"admin\",\"password\":\"admin-pass\"}", old);
            AuthenticationServlet servlet = new AuthenticationServlet(verifier(Role.LIBRARIAN,
                    MemberStatus.ACTIVE, "admin", "admin-pass", 11));
            initialize(servlet);
            servlet.service(request.proxy, new ResponseState().proxy);
            return old.invalidated && request.session != old
                    && !old.id.equals(request.session.id);
        });
        test("member cannot obtain librarian authorization", () -> {
            LoginFixture member = login(Role.MEMBER, MemberStatus.ACTIVE,
                    "student", "student-pass", "student-pass", null);
            BackendAuthorizationService auth = authorization(user(22, Role.MEMBER,
                    MemberStatus.ACTIVE), activeMember(22, "LIB22"));
            return status(403, () -> auth.requireLibrarian(member.request.proxy));
        });
        test("client-supplied role cannot escalate", () -> {
            RequestState request = new RequestState("POST", "/api/auth/login", "application/json",
                    "{\"username\":\"student\",\"password\":\"student-pass\",\"role\":\"LIBRARIAN\"}", null);
            AuthenticationServlet servlet = new AuthenticationServlet(verifier(Role.MEMBER,
                    MemberStatus.ACTIVE, "student", "student-pass", 22));
            initialize(servlet);
            servlet.service(request.proxy, new ResponseState().proxy);
            return BackendSession.principal(request.proxy).role() == Role.MEMBER;
        });
        test("missing session receives 401", () -> {
            RequestState request = new RequestState("GET", "/api/me", null, "", null);
            ResponseState response = new ResponseState();
            MeServlet servlet = new MeServlet(authorization(null, null));
            initialize(servlet);
            servlet.service(request.proxy, response.proxy);
            return response.status == 401;
        });
        test("invalid or inactive session receives 401", () -> {
            SessionState session = new SessionState();
            session.values.put(BackendSession.PRINCIPAL_ATTRIBUTE,
                    new BackendPrincipal(22, Role.MEMBER));
            RequestState request = new RequestState("GET", "/api/me", null, "", session);
            ResponseState response = new ResponseState();
            MeServlet servlet = new MeServlet(
                    authorization(user(22, Role.MEMBER, MemberStatus.BLOCKED), null));
            initialize(servlet);
            servlet.service(request.proxy, response.proxy);
            return response.status == 401 && session.invalidated;
        });
        test("database role change invalidates the old principal", () -> {
            SessionState session = new SessionState();
            session.values.put(BackendSession.PRINCIPAL_ATTRIBUTE,
                    new BackendPrincipal(11, Role.LIBRARIAN));
            RequestState request = new RequestState("GET", "/api/me", null, "", session);
            ResponseState response = new ResponseState();
            MeServlet servlet = new MeServlet(
                    authorization(user(11, Role.MEMBER, MemberStatus.ACTIVE), null));
            initialize(servlet);
            servlet.service(request.proxy, response.proxy);
            return response.status == 401 && session.invalidated;
        });
        test("logout invalidates the HTTP session", () -> {
            SessionState session = new SessionState();
            RequestState request = new RequestState("POST", "/api/auth/logout", null, "", session);
            ResponseState response = new ResponseState();
            LogoutServlet servlet = new LogoutServlet();
            initialize(servlet);
            servlet.service(request.proxy, response.proxy);
            return session.invalidated && response.status == 200
                    && response.body().contains("\"loggedOut\":true");
        });
        test("repeated logout remains safe", () -> {
            RequestState request = new RequestState("POST", "/api/auth/logout", null, "", null);
            ResponseState response = new ResponseState();
            LogoutServlet servlet = new LogoutServlet();
            initialize(servlet);
            servlet.service(request.proxy, response.proxy);
            return response.status == 200 && response.body().contains("loggedOut");
        });
        test("password hashes and salts are omitted from JSON", () -> {
            User secretUser = new User(1, "safe", "HASH_SENTINEL", "SALT_SENTINEL",
                    "PBKDF2WithHmacSHA256", 1000, Role.LIBRARIAN,
                    MemberStatus.ACTIVE, "Safe User", "safe@example.test", "0000000000");
            String raw = JsonUtil.toJson(secretUser);
            String safe = JsonUtil.toJson(SafeUser.from(secretUser));
            return !raw.contains("HASH_SENTINEL") && !raw.contains("SALT_SENTINEL")
                    && !safe.contains("password") && !safe.contains("salt");
        });
        test("invalidated session cannot authorize later request", () -> {
            SessionState session = new SessionState();
            session.values.put(BackendSession.PRINCIPAL_ATTRIBUTE,
                    new BackendPrincipal(11, Role.LIBRARIAN));
            RequestState request = new RequestState("GET", "/api/me", null, "", session);
            BackendSession.invalidate(request.proxy);
            return BackendSession.principal(request.proxy) == null;
        });
        test("Servlet login does not modify the desktop session", () -> {
            if (AuthenticatedSession.currentUser() != null) return false;
            login(Role.MEMBER, MemberStatus.ACTIVE,
                    "student", "student-pass", "student-pass", null);
            return AuthenticatedSession.currentUser() == null;
        });
        test("active librarian retains librarian authorization", () -> {
            LoginFixture librarian = login(Role.LIBRARIAN, MemberStatus.ACTIVE,
                    "admin", "admin-pass", "admin-pass", null);
            return authorization(user(11, Role.LIBRARIAN, MemberStatus.ACTIVE), null)
                    .requireLibrarian(librarian.request.proxy).getRole() == Role.LIBRARIAN;
        });
        test("member cannot access another member's records", () -> {
            LoginFixture member = login(Role.MEMBER, MemberStatus.ACTIVE,
                    "student", "student-pass", "student-pass", null);
            BackendAuthorizationService auth = authorization(user(22, Role.MEMBER,
                    MemberStatus.ACTIVE), activeMember(22, "LIB22"));
            return status(403, () -> auth.requireMemberOwnership(member.request.proxy, "LIB99"));
        });
        test("malformed login JSON returns 400 envelope", () -> {
            RequestState request = new RequestState("POST", "/api/auth/login",
                    "application/json", "{bad-json", null);
            ResponseState response = new ResponseState();
            AuthenticationServlet servlet = new AuthenticationServlet(verifier(Role.MEMBER,
                    MemberStatus.ACTIVE, "student", "student-pass", 22));
            initialize(servlet);
            servlet.service(request.proxy, response.proxy);
            return response.status == 400 && response.body().contains("\"success\":false")
                    && response.body().contains("\"data\":null");
        });
        test("unsupported HTTP method returns 405 envelope", () -> {
            RequestState request = new RequestState("GET", "/api/auth/login", null, "", null);
            ResponseState response = new ResponseState();
            AuthenticationServlet servlet = new AuthenticationServlet(verifier(Role.MEMBER,
                    MemberStatus.ACTIVE, "student", "student-pass", 22));
            initialize(servlet);
            servlet.service(request.proxy, response.proxy);
            return response.status == 405 && response.body().contains("\"success\":false");
        });
        test("CSRF filter blocks a state change without token", () -> {
            SessionState session = new SessionState();
            session.values.put(BackendSession.CSRF_ATTRIBUTE, "expected-token");
            RequestState request = new RequestState("POST", "/api/auth/logout", null, "", session);
            ResponseState response = new ResponseState();
            boolean[] called = {false};
            new CsrfFilter().doFilter(request.proxy, response.proxy,
                    (incoming, outgoing) -> called[0] = true);
            return response.status == 403 && !called[0];
        });
        test("CSRF filter accepts the matching session token", () -> {
            SessionState session = new SessionState();
            session.values.put(BackendSession.CSRF_ATTRIBUTE, "expected-token");
            RequestState request = new RequestState("POST", "/api/auth/logout", null, "", session);
            request.headers.put("X-CSRF-Token", "expected-token");
            ResponseState response = new ResponseState();
            boolean[] called = {false};
            new CsrfFilter().doFilter(request.proxy, response.proxy,
                    (incoming, outgoing) -> called[0] = true);
            return called[0];
        });
        test("CSRF filter blocks login without custom request header", () -> {
            RequestState request = new RequestState("POST", "/api/auth/login",
                    "application/json", "{}", null);
            ResponseState response = new ResponseState();
            boolean[] called = {false};
            new CsrfFilter().doFilter(request.proxy, response.proxy,
                    (incoming, outgoing) -> called[0] = true);
            return response.status == 403 && !called[0];
        });
        test("authenticated member can retrieve catalogue", () -> {
            ResponseState response = invoke(bookServlet(Role.MEMBER, 22,
                    new MemoryBooks(true)), "GET", "/", null,
                    sessionFor(22, Role.MEMBER));
            return response.status == 200 && response.body().contains("\"title\":\"Sample\"");
        });
        test("unauthenticated catalogue request receives 401", () -> {
            ResponseState response = invoke(bookServlet(Role.MEMBER, 22,
                    new MemoryBooks(true)), "GET", "/", null, null);
            return response.status == 401;
        });
        test("member cannot create a book", () -> {
            MemoryBooks books = new MemoryBooks(false);
            ResponseState response = invoke(bookServlet(Role.MEMBER, 22, books), "POST", "/",
                    validBookJson(), sessionFor(22, Role.MEMBER));
            return response.status == 403 && books.items.isEmpty();
        });
        test("member cannot update a book", () -> {
            MemoryBooks books = new MemoryBooks(true);
            ResponseState response = invoke(bookServlet(Role.MEMBER, 22, books), "PUT", "/1",
                    validBookJson(), sessionFor(22, Role.MEMBER));
            return response.status == 403 && books.updateCalls == 0;
        });
        test("member cannot delete a book", () -> {
            MemoryBooks books = new MemoryBooks(true);
            ResponseState response = invoke(bookServlet(Role.MEMBER, 22, books), "DELETE", "/1",
                    null, sessionFor(22, Role.MEMBER));
            return response.status == 403 && books.deleteCalls == 0;
        });
        test("librarian can create read update and delete books", () -> {
            MemoryBooks books = new MemoryBooks(false);
            BookServlet servlet = bookServlet(Role.LIBRARIAN, 11, books);
            SessionState session = sessionFor(11, Role.LIBRARIAN);
            ResponseState created = invoke(servlet, "POST", "/", validBookJson(), session);
            ResponseState fetched = invoke(servlet, "GET", "/1", null, session);
            ResponseState updated = invoke(servlet, "PUT", "/1",
                    validBookJson("Updated"), session);
            ResponseState deleted = invoke(servlet, "DELETE", "/1", null, session);
            return created.status == 201 && fetched.status == 200 && updated.status == 200
                    && deleted.status == 200 && books.items.isEmpty();
        });
        test("invalid book IDs are rejected", () -> {
            ResponseState response = invoke(bookServlet(Role.MEMBER, 22,
                    new MemoryBooks(true)), "GET", "/abc", null,
                    sessionFor(22, Role.MEMBER));
            return response.status == 400;
        });
        test("invalid book JSON returns 400", () -> {
            ResponseState response = invoke(bookServlet(Role.LIBRARIAN, 11,
                    new MemoryBooks(false)), "POST", "/", "{bad",
                    sessionFor(11, Role.LIBRARIAN));
            return response.status == 400;
        });
        test("missing books return 404", () -> {
            ResponseState response = invoke(bookServlet(Role.MEMBER, 22,
                    new MemoryBooks(false)), "GET", "/999", null,
                    sessionFor(22, Role.MEMBER));
            return response.status == 404;
        });
        test("client role cannot escalate book permissions", () -> {
            MemoryBooks books = new MemoryBooks(false);
            String body = validBookJson().replace("}", ",\"role\":\"LIBRARIAN\"}");
            ResponseState response = invoke(bookServlet(Role.MEMBER, 22, books),
                    "POST", "/", body, sessionFor(22, Role.MEMBER));
            return response.status == 403 && books.items.isEmpty();
        });
        test("concurrent users keep separate authorization contexts",
                SecurityTests::concurrentContexts);
        test("request principal scope leaves desktop session untouched", () -> {
            long desktopId = AuthenticatedSession.authenticatedUserId();
            boolean scoped = AuthorizationContext.withPrincipal(22, Role.MEMBER,
                    () -> AuthorizationContext.authenticatedUserId() == 22
                            && AuthenticatedSession.authenticatedUserId() == desktopId);
            return scoped && AuthorizationContext.authenticatedUserId() == 0
                    && AuthenticatedSession.authenticatedUserId() == desktopId;
        });

        System.out.println("Tests: " + (passed + failed) + ", passed: " + passed
                + ", failed: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static LoginFixture login(Role role, MemberStatus status, String username,
            String correctPassword, String submittedPassword, SessionState existing) throws Exception {
        String body = new Gson().toJson(Map.of("username", username, "password", submittedPassword));
        RequestState request = new RequestState("POST", "/api/auth/login", "application/json",
                body, existing);
        ResponseState response = new ResponseState();
        AuthenticationServlet servlet = new AuthenticationServlet(verifier(role, status,
                username, correctPassword, role == Role.LIBRARIAN ? 11 : 22));
        initialize(servlet);
        servlet.service(request.proxy, response.proxy);
        return new LoginFixture(request, response);
    }

    private static BookServlet bookServlet(Role role, long id, MemoryBooks books) {
        User account = user(id, role, MemberStatus.ACTIVE);
        BackendAuthorizationService auth = authorization(account, null);
        return new BookServlet(books, auth) {
            @Override
            <T> T withPrincipalScope(BackendPrincipal principal,
                    library.management.system.service.AuthorizationService.AuthenticatedWork<T> work)
                    throws LibraryException {
                return AuthorizationContext.withPrincipal(
                        principal.userId(), principal.role(), work::run);
            }
        };
    }

    private static ResponseState invoke(BookServlet servlet, String method,
            String pathInfo, String body, SessionState session) throws Exception {
        RequestState request = new RequestState(method, "/api/books",
                body == null ? null : "application/json", body == null ? "" : body,
                session, pathInfo);
        ResponseState response = new ResponseState();
        initialize(servlet);
        servlet.service(request.proxy, response.proxy);
        return response;
    }

    private static SessionState sessionFor(long userId, Role role) {
        SessionState session = new SessionState();
        session.values.put(BackendSession.PRINCIPAL_ATTRIBUTE,
                new BackendPrincipal(userId, role));
        session.values.put(BackendSession.CSRF_ATTRIBUTE, "test-csrf-token");
        return session;
    }

    private static String validBookJson() {
        return validBookJson("Sample");
    }

    private static String validBookJson(String title) {
        return new Gson().toJson(Map.of(
                "isbn", "9780306406157",
                "title", title,
                "author", "Test Author",
                "category", "BOOK",
                "publicationYear", 2024,
                "totalCopies", 3,
                "itemType", "BOOK",
                "publisher", "Test Press",
                "description", "Test catalog item"));
    }

    private static boolean concurrentContexts() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        try {
            var librarian = pool.submit(() -> AuthorizationContext.withPrincipal(
                    11, Role.LIBRARIAN, () -> {
                        entered.countDown();
                        if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException();
                        return AuthorizationContext.authenticatedUserId() + ":"
                                + AuthorizationContext.authenticatedRole();
                    }));
            var member = pool.submit(() -> AuthorizationContext.withPrincipal(
                    22, Role.MEMBER, () -> {
                        entered.countDown();
                        if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException();
                        return AuthorizationContext.authenticatedUserId() + ":"
                                + AuthorizationContext.authenticatedRole();
                    }));
            boolean bothEntered = entered.await(5, TimeUnit.SECONDS);
            release.countDown();
            return bothEntered && "11:Librarian".equals(librarian.get(5, TimeUnit.SECONDS))
                    && "22:Member".equals(member.get(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private static final class MemoryBooks implements BookOperations {
        final Map<Integer, LibraryItem> items = new HashMap<>();
        int nextId = 1;
        int updateCalls;
        int deleteCalls;

        MemoryBooks(boolean seed) {
            if (seed) {
                Book book = new Book(1, "Sample", "Test Author", "9780306406157",
                        ItemCategory.BOOK, 3, 3);
                book.setPublicationYear(2024);
                items.put(1, book);
                nextId = 2;
            }
        }

        @Override public List<LibraryItem> search(String keyword) {
            if (keyword == null || keyword.isBlank()) return new ArrayList<>(items.values());
            return items.values().stream().filter(item -> item.getTitle().contains(keyword)
                    || item.getAuthor().contains(keyword) || item.getIsbn().contains(keyword))
                    .toList();
        }
        @Override public Optional<LibraryItem> findById(int id) {
            return Optional.ofNullable(items.get(id));
        }
        @Override public LibraryItem addBook(String isbn, String title, String author,
                String category, int year, int copies, String publisher, String description) {
            Book book = new Book(nextId++, title, author, isbn,
                    ItemCategory.valueOf(category.toUpperCase()), copies, copies);
            book.setPublicationYear(year);
            book.setPublisher(publisher);
            book.setDescription(description);
            items.put(book.getItemId(), book);
            return book;
        }
        @Override public LibraryItem addReferenceBook(String isbn, String title, String author,
                String category, int year, int copies, String publisher, String description) {
            return addBook(isbn, title, author, category, year, copies, publisher, description);
        }
        @Override public boolean update(LibraryItem book) {
            updateCalls++;
            if (!items.containsKey(book.getItemId())) return false;
            items.put(book.getItemId(), book);
            return true;
        }
        @Override public boolean delete(int id) {
            deleteCalls++;
            return items.remove(id) != null;
        }
    }

    private static CredentialVerifier verifier(Role role, MemberStatus status,
            String expectedUsername, String expectedPassword, long id) {
        PasswordUtil.PasswordHash hash = PasswordUtil.hashPassword(expectedPassword.toCharArray());
        return (username, password) -> {
            if (!expectedUsername.equals(username)
                    || !PasswordUtil.verifyPassword(password, hash.salt(), hash.hash(),
                            hash.scheme(), hash.iterations())
                    || status != MemberStatus.ACTIVE) {
                throw new AuthenticationException("Credentials are not accepted.");
            }
            return user(id, role, status);
        };
    }

    private static User user(long id, Role role, MemberStatus status) {
        return new User(id, "user" + id, "HASH_SENTINEL", "SALT_SENTINEL",
                "PBKDF2WithHmacSHA256", 1000, role, status,
                "Test User", "test@example.test", "0000000000");
    }

    private static Member activeMember(long userId, String memberId) {
        return new StudentMember(memberId, MemberStatus.ACTIVE,
                "Test Member", "member@example.test", "0000000000");
    }

    private static BackendAuthorizationService authorization(User user, Member member) {
        return new BackendAuthorizationService(new AccountRepository() {
            @Override public Optional<User> findUserById(long id) {
                return user != null && user.getUserId() == id ? Optional.of(user) : Optional.empty();
            }
            @Override public Optional<Member> findMemberByUserId(long id) {
                return user != null && member != null && user.getUserId() == id
                        ? Optional.of(member) : Optional.empty();
            }
        });
    }

    private static boolean status(int expected, CheckedAction action) throws Exception {
        try { action.run(); return false; }
        catch (ApiException exception) { return exception.statusCode() == expected; }
    }

    private static void test(String name, CheckedBoolean test) throws Exception {
        if (test.run()) { passed++; System.out.println("PASS: " + name); }
        else { failed++; System.out.println("FAIL: " + name); }
    }

    private static void initialize(Servlet servlet) throws Exception {
        ServletContext context = (ServletContext) Proxy.newProxyInstance(
                ServletContext.class.getClassLoader(), new Class<?>[]{ServletContext.class},
                (proxy, method, args) -> {
                    if ("log".equals(method.getName()) && args != null && args.length > 0) {
                        System.out.println("TEST_LOG: " + args[0]);
                    }
                    return defaultValue(method.getReturnType());
                });
        ServletConfig config = (ServletConfig) Proxy.newProxyInstance(
                ServletConfig.class.getClassLoader(), new Class<?>[]{ServletConfig.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getServletContext" -> context;
                    case "getServletName" -> "security-test";
                    case "getInitParameterNames" -> java.util.Collections.emptyEnumeration();
                    default -> defaultValue(method.getReturnType());
                });
        servlet.init(config);
    }

    @FunctionalInterface private interface CheckedBoolean { boolean run() throws Exception; }
    @FunctionalInterface private interface CheckedAction { void run() throws Exception; }

    private record LoginFixture(RequestState request, ResponseState response) {
        SessionState session() { return request.session; }
    }

    private static final class SessionState implements InvocationHandler {
        private static final AtomicInteger IDS = new AtomicInteger();
        final Map<String, Object> values = new HashMap<>();
        final String id = "session-" + IDS.incrementAndGet();
        final HttpSession proxy = (HttpSession) Proxy.newProxyInstance(
                HttpSession.class.getClassLoader(), new Class<?>[]{HttpSession.class}, this);
        boolean invalidated;

        @Override public Object invoke(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "getId" -> id;
                case "getAttribute" -> values.get((String) args[0]);
                case "setAttribute" -> { values.put((String) args[0], args[1]); yield null; }
                case "removeAttribute" -> { values.remove((String) args[0]); yield null; }
                case "invalidate" -> { invalidated = true; values.clear(); yield null; }
                case "setMaxInactiveInterval" -> null;
                case "getMaxInactiveInterval" -> BackendSession.SESSION_TIMEOUT_SECONDS;
                case "isNew" -> false;
                case "toString" -> id;
                default -> defaultValue(method.getReturnType());
            };
        }
    }

    private static final class RequestState implements InvocationHandler {
        final Map<String, String> headers = new HashMap<>();
        final String method;
        final String path;
        final String pathInfo;
        final String contentType;
        final String body;
        final HttpServletRequest proxy = (HttpServletRequest) Proxy.newProxyInstance(
                HttpServletRequest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, this);
        SessionState session;

        RequestState(String method, String path, String contentType, String body,
                SessionState session) {
            this(method, path, contentType, body, session, null);
        }

        RequestState(String method, String path, String contentType, String body,
                SessionState session, String pathInfo) {
            this.method = method;
            this.path = path;
            this.contentType = contentType;
            this.body = body;
            this.session = session;
            this.pathInfo = pathInfo;
        }

        @Override public Object invoke(Object proxy, Method methodInfo, Object[] args) {
            return switch (methodInfo.getName()) {
                case "getMethod" -> method;
                case "getServletPath" -> path;
                case "getPathInfo" -> pathInfo;
                case "getParameter" -> null;
                case "getContentType" -> contentType;
                case "getReader" -> new BufferedReader(new StringReader(body));
                case "getHeader" -> headers.get((String) args[0]);
                case "getSession" -> getSession(args);
                case "getServerPort" -> 443;
                case "getServerName" -> "localhost";
                case "isSecure" -> true;
                case "toString" -> method + " " + path;
                default -> defaultValue(methodInfo.getReturnType());
            };
        }

        private HttpSession getSession(Object[] args) {
            boolean create = args == null || args.length == 0 || Boolean.TRUE.equals(args[0]);
            if (session != null && session.invalidated) session = null;
            if (session == null && create) session = new SessionState();
            return session == null ? null : session.proxy;
        }
    }

    private static final class ResponseState implements InvocationHandler {
        final StringWriter output = new StringWriter();
        final PrintWriter writer = new PrintWriter(output);
        final HttpServletResponse proxy = (HttpServletResponse) Proxy.newProxyInstance(
                HttpServletResponse.class.getClassLoader(),
                new Class<?>[]{HttpServletResponse.class}, this);
        int status;
        String contentType;

        String body() { writer.flush(); return output.toString(); }

        @Override public Object invoke(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "setStatus" -> { status = (int) args[0]; yield null; }
                case "getStatus" -> status;
                case "setContentType" -> { contentType = (String) args[0]; yield null; }
                case "getContentType" -> contentType;
                case "getWriter" -> writer;
                case "isCommitted" -> false;
                case "toString" -> "mock-response";
                default -> defaultValue(method.getReturnType());
            };
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }
}
