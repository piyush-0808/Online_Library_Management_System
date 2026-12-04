package library.management.system.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Field;

import library.management.system.exception.LibraryException;
import library.management.system.exception.InvalidInputException;
import library.management.system.db.DBConnection;
import library.management.system.item.Book;
import library.management.system.item.Borrowable;
import library.management.system.item.ItemFactory;
import library.management.system.item.LibraryItem;
import library.management.system.item.ReferenceBook;
import library.management.system.item.Reservable;
import library.management.system.member.FacultyMember;
import library.management.system.member.Member;
import library.management.system.member.MemberFactory;
import library.management.system.member.StudentMember;
import library.management.system.model.Fine;
import library.management.system.model.ItemCategory;
import library.management.system.model.MemberStatus;
import library.management.system.model.MemberType;
import library.management.system.model.Reservation;
import library.management.system.model.Role;
import library.management.system.model.User;
import library.management.system.util.PasswordUtil;
import library.management.system.util.Validator;

/** Small JDK-only regression suite for deterministic, database-independent logic. */
public final class Phase3UnitTests {

    private int passed;
    private int failed;

    private Phase3UnitTests() { }

    public static void main(String[] args) throws Exception {
        Phase3UnitTests suite = new Phase3UnitTests();
        suite.runAll();
        System.out.printf("Tests: %d, passed: %d, failed: %d%n",
                suite.passed + suite.failed, suite.passed, suite.failed);
        if (suite.failed > 0) {
            throw new AssertionError("One or more unit tests failed.");
        }
    }

    private void runAll() throws Exception {
        // DBConnection is a process singleton; exercise its override before service DAOs initialize it.
        run("External database configuration overrides classpath defaults", this::externalDbConfig);
        run("PBKDF2 current hash verifies", this::pbkdf2HashVerifies);
        run("PBKDF2 rejects incorrect password", this::pbkdf2RejectsWrongPassword);
        run("Legacy SHA-256 verifies and requests migration", this::legacyMigration);
        run("Character-array password paths verify and clear", this::characterArrayPasswords);
        run("Session returns a defensive user view", this::sessionViewIsDefensive);
        run("Modified user ID cannot impersonate a librarian", this::modifiedIdCannotImpersonate);
        run("Modified member role cannot grant librarian access", this::modifiedRoleCannotEscalate);
        run("Cleared session blocks later authorization", this::clearedSessionDenied);
        run("Active librarian authorization remains valid", this::activeLibrarianAuthorization);
        run("Member/account authorization uses immutable identity", this::memberScopeUsesImmutableId);
        run("Malformed password hash is rejected", this::malformedHashRejected);
        run("Email and phone validation", this::contactValidation);
        run("ISBN shape validation", this::isbnValidation);
        run("Username and password validation", this::credentialValidation);
        run("Copy count validation", this::copyCountValidation);
        run("Student borrowing limits", this::studentBorrowingRules);
        run("Faculty borrowing limits", this::facultyBorrowingRules);
        run("Student and faculty fine rates", this::memberFineRules);
        run("Pending and blocked member restrictions", this::inactiveMemberRestrictions);
        run("Active member can borrow", this::activeMemberAllowed);
        run("Book is borrowable and reservable", this::bookCapabilities);
        run("Reference book cannot be borrowed or reserved", this::referenceBookRestrictions);
        run("Inventory setter clamps available copies", this::inventoryBounds);
        run("Unpaid fine balance", this::unpaidFineBalance);
        run("Partial fine balance", this::partialFineBalance);
        run("Paid fine has zero outstanding balance", this::paidFineBalance);
        run("Reservation queue orders FIFO with ID tie-break", this::reservationFifo);
        run("Reservation status flags", this::reservationStatuses);
        run("Factories return the expected parent types", this::factoryTypes);
        run("HTTP client preserves session cookie and CSRF token", BackendHttpClientTests::verifySessionCookieAndCsrf);
        run("Remote service adapters initialize without desktop DB", this::remoteAdaptersDoNotOpenDatabase);
    }

    private void pbkdf2HashVerifies() {
        PasswordUtil.PasswordHash hash = PasswordUtil.hashPassword("test-password");
        check(PasswordUtil.CURRENT_SCHEME.equals(hash.scheme()), "wrong hash scheme");
        check(hash.iterations() == PasswordUtil.CURRENT_ITERATIONS, "wrong work factor");
        check(PasswordUtil.verifyPassword("test-password", hash.salt(), hash.hash(),
                hash.scheme(), hash.iterations()), "correct password did not verify");
        check(!PasswordUtil.needsUpgrade(hash.scheme(), hash.iterations()),
                "current hash unexpectedly requires upgrade");
    }

    private void pbkdf2RejectsWrongPassword() {
        PasswordUtil.PasswordHash hash = PasswordUtil.hashPassword("right-password");
        check(!PasswordUtil.verifyPassword("wrong-password", hash.salt(), hash.hash(),
                hash.scheme(), hash.iterations()), "incorrect password verified");
    }

    private void legacyMigration() throws Exception {
        String password = "legacy-password";
        String salt = "legacy-salt";
        String legacyHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest((salt + password).getBytes(StandardCharsets.UTF_8)));
        check(PasswordUtil.verifyPassword(password, salt, legacyHash,
                PasswordUtil.LEGACY_SCHEME, 0), "legacy password did not verify");
        check(PasswordUtil.needsUpgrade(PasswordUtil.LEGACY_SCHEME, 0),
                "legacy hash did not request migration");
        PasswordUtil.PasswordHash upgraded = PasswordUtil.hashPassword(password);
        check(PasswordUtil.verifyPassword(password, upgraded.salt(), upgraded.hash(),
                upgraded.scheme(), upgraded.iterations()), "upgraded hash did not verify");
        check(!PasswordUtil.verifyPassword("wrong-password", salt, legacyHash,
                PasswordUtil.LEGACY_SCHEME, 0), "legacy hash accepted wrong password");
    }

    private void characterArrayPasswords() throws Exception {
        char[] password = "array-password".toCharArray();
        PasswordUtil.PasswordHash hash = PasswordUtil.hashPassword(password);
        check(PasswordUtil.verifyPassword(password, hash.salt(), hash.hash(),
                hash.scheme(), hash.iterations()), "char[] PBKDF2 verification failed");

        String salt = "legacy-array-salt";
        String value = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest((salt + "array-password").getBytes(StandardCharsets.UTF_8)));
        check(PasswordUtil.verifyPassword(password, salt, value,
                PasswordUtil.LEGACY_SCHEME, 0), "char[] legacy verification failed");
        java.util.Arrays.fill(password, '\0');
        check(PasswordUtil.verifyPassword(password, hash.salt(), hash.hash(),
                hash.scheme(), hash.iterations()) == false,
                "cleared character array still verified");
    }

    private void sessionViewIsDefensive() {
        try {
            AuthenticatedSession.establish(testUser(77, Role.MEMBER));
            User exposed = AuthenticatedSession.currentUser();
            exposed.setUserId(1);
            exposed.setRole(Role.LIBRARIAN);
            exposed.setStatus(MemberStatus.BLOCKED);
            User nextView = AuthenticatedSession.currentUser();
            check(AuthenticatedSession.authenticatedUserId() == 77,
                    "returned user changed the session ID");
            check(nextView.getUserId() == 77 && nextView.getRole() == Role.MEMBER
                            && nextView.getStatus() == MemberStatus.ACTIVE,
                    "returned user changed the stored session snapshot");
            check(nextView.getPasswordHash() == null && nextView.getSalt() == null,
                    "session view exposed password material");
        } finally {
            AuthenticatedSession.clear();
        }
    }

    private void modifiedIdCannotImpersonate() throws Exception {
        try {
            AuthenticatedSession.establish(testUser(77, Role.MEMBER));
            AuthenticatedSession.currentUser().setUserId(1);
            AtomicLong lookedUpId = new AtomicLong();
            boolean denied = false;
            try {
                AuthorizationService.requireActiveLibrarian(77, id -> {
                    lookedUpId.set(id);
                    return Optional.of(testUser(id,
                            id == 1 ? Role.LIBRARIAN : Role.MEMBER));
                });
            } catch (InvalidInputException expected) {
                denied = true;
            }
            check(lookedUpId.get() == 77,
                    "authorization looked up the mutable returned ID");
            check(denied, "member was authorized using another librarian's ID");
        } finally {
            AuthenticatedSession.clear();
        }
    }

    private void modifiedRoleCannotEscalate() throws Exception {
        try {
            AuthenticatedSession.establish(testUser(77, Role.MEMBER));
            User exposed = AuthenticatedSession.currentUser();
            exposed.setRole(Role.LIBRARIAN);
            boolean denied = false;
            try {
                AuthorizationService.requireActiveLibrarian(77,
                        id -> Optional.of(testUser(id, Role.MEMBER)));
            } catch (InvalidInputException expected) {
                denied = true;
            }
            check(denied, "modified member view granted librarian access");
        } finally {
            AuthenticatedSession.clear();
        }
    }

    private void clearedSessionDenied() throws Exception {
        AuthenticatedSession.establish(testUser(9, Role.LIBRARIAN));
        AuthenticatedSession.clear();
        boolean denied = false;
        try {
            AuthorizationService.requireActiveLibrarian(9,
                    id -> { throw new AssertionError("lookup ran after logout"); });
        } catch (InvalidInputException expected) {
            denied = true;
        }
        check(denied && AuthenticatedSession.authenticatedUserId() == 0,
                "cleared session remained authorized");
    }

    private void activeLibrarianAuthorization() throws Exception {
        try {
            AuthenticatedSession.establish(testUser(9, Role.LIBRARIAN));
            User authorized = AuthorizationService.requireActiveLibrarian(9,
                    id -> Optional.of(testUser(id, Role.LIBRARIAN)));
            check(authorized.getUserId() == 9,
                    "active authenticated librarian was unexpectedly rejected");
        } finally {
            AuthenticatedSession.clear();
        }
    }

    private void memberScopeUsesImmutableId() throws Exception {
        try {
            AuthenticatedSession.establish(testUser(77, Role.MEMBER));
            AuthenticatedSession.currentUser().setUserId(1);
            AtomicLong accountLookupId = new AtomicLong();
            AtomicLong memberLookupId = new AtomicLong();
            User scoped = AuthorizationService.requireMemberScope("M77", id -> {
                accountLookupId.set(id);
                return Optional.of(testUser(id, Role.MEMBER));
            }, id -> {
                memberLookupId.set(id);
                return Optional.of("M77");
            });
            check(scoped.getUserId() == 77 && accountLookupId.get() == 77
                            && memberLookupId.get() == 77,
                    "member scope used a mutable session ID");

            boolean denied = false;
            try {
                AuthorizationService.requireAccountScope(1,
                        id -> Optional.of(testUser(id, Role.MEMBER)));
            } catch (InvalidInputException expected) {
                denied = true;
            }
            check(denied, "member accessed another account by changing its ID");
        } finally {
            AuthenticatedSession.clear();
        }
    }

    private static User testUser(long id, Role role) {
        return new User(id, "test-" + id, null, null, role, MemberStatus.ACTIVE);
    }

    private void externalDbConfig() throws Exception {
        Path config = Files.createTempFile("lms-db-config-test", ".properties");
        String url = "jdbc:mysql://127.0.0.1:1/test_db";
        String user = "unit_test_user";
        String password = "unit_test_only_value";
        try {
            Files.writeString(config, "db.url=" + url + "\ndb.user=" + user
                    + "\ndb.password=" + password + "\n");
            System.setProperty("library.db.config", config.toString());
            DBConnection connection = DBConnection.getInstance();
            check(field(connection, "url").equals(url), "external URL was not loaded");
            check(field(connection, "user").equals(user), "external user was not loaded");
            check(field(connection, "password").equals(password),
                    "external password was not loaded");
        } finally {
            System.clearProperty("library.db.config");
            Files.deleteIfExists(config);
        }
    }

    private static String field(DBConnection connection, String name) throws Exception {
        Field field = DBConnection.class.getDeclaredField(name);
        field.setAccessible(true);
        return (String) field.get(connection);
    }

    private void malformedHashRejected() {
        check(!PasswordUtil.verifyPassword("x", "not-hex", "bad",
                PasswordUtil.CURRENT_SCHEME, PasswordUtil.CURRENT_ITERATIONS),
                "malformed hash data should be rejected");
    }

    private void contactValidation() {
        check(Validator.isValidEmail("student@example.edu"), "valid email rejected");
        check(!Validator.isValidEmail("student-at-example"), "invalid email accepted");
        check(Validator.isValidPhone("9876543210"), "valid phone rejected");
        check(!Validator.isValidPhone("98765"), "short phone accepted");
    }

    private void isbnValidation() {
        check(Validator.isValidISBN("978-1-56619-909-4"), "formatted ISBN-13 rejected");
        check(Validator.isValidISBN("0306406152"), "ISBN-10 shape rejected");
        check(!Validator.isValidISBN("not-an-isbn"), "non-numeric ISBN accepted");
    }

    private void credentialValidation() {
        check(Validator.isValidUsername("library.user_1"), "valid username rejected");
        check(!Validator.isValidUsername("ab"), "short username accepted");
        check(Validator.isValidPassword("secret1"), "valid-length password rejected");
        check(!Validator.isValidPassword("123"), "short password accepted");
    }

    private void copyCountValidation() {
        check(Validator.isValidCopyCount(1), "positive copy count rejected");
        check(!Validator.isValidCopyCount(0), "zero total copies accepted");
        check(Validator.isValidAvailableCopies(4, 0), "zero available copies rejected");
        check(Validator.isValidAvailableCopies(4, 4), "all copies available rejected");
        check(!Validator.isValidAvailableCopies(4, 5), "availability above total accepted");
        check(!Validator.isValidAvailableCopies(4, -1), "negative availability accepted");
    }

    private void studentBorrowingRules() {
        Member student = new StudentMember("S1", MemberStatus.ACTIVE,
                "Student", "s@example.edu", "9876543210");
        check(student.getMaxBooks() == 3, "student limit must be 3");
        check(student.getLoanDays() == 14, "student loan period must be 14 days");
    }

    private void facultyBorrowingRules() {
        Member faculty = new FacultyMember("F1", MemberStatus.ACTIVE,
                "Faculty", "f@example.edu", "9876543211");
        check(faculty.getMaxBooks() == 10, "faculty limit must be 10");
        check(faculty.getLoanDays() == 30, "faculty loan period must be 30 days");
    }

    private void memberFineRules() {
        Member student = new StudentMember("S1", MemberStatus.ACTIVE, "S", "s@x.edu", "9876543210");
        Member faculty = new FacultyMember("F1", MemberStatus.ACTIVE, "F", "f@x.edu", "9876543211");
        check(student.calculateFine(3) == 15.0, "student fine should be Rs 15");
        check(faculty.calculateFine(3) == 6.0, "faculty fine should be Rs 6");
        check(student.calculateFine(0) == 0.0, "non-overdue student fine should be zero");
        check(faculty.calculateFine(-1) == 0.0, "negative overdue days should yield zero");
    }

    private void inactiveMemberRestrictions() throws Exception {
        expectLibraryException(new StudentMember("S1", MemberStatus.PENDING,
                "S", "s@x.edu", "9876543210"));
        expectLibraryException(new FacultyMember("F1", MemberStatus.BLOCKED,
                "F", "f@x.edu", "9876543211"));
    }

    private void activeMemberAllowed() throws Exception {
        new StudentMember("S1", MemberStatus.ACTIVE,
                "S", "s@x.edu", "9876543210").ensureCanBorrow();
    }

    private void bookCapabilities() {
        Book book = new Book(1, "Title", "Author", "1234567890",
                ItemCategory.BOOK, 2, 1);
        check(book instanceof Borrowable && ((Borrowable) book).isBorrowable(),
                "normal book should be borrowable");
        check(book instanceof Reservable && ((Reservable) book).isReservable(),
                "normal book should be reservable");
        check(book.isAvailable(), "book with an available copy reported unavailable");
    }

    private void referenceBookRestrictions() {
        ReferenceBook book = new ReferenceBook(2, "Reference", "Author", "1234567891",
                ItemCategory.REFERENCE, 1, 1);
        check(!(book instanceof Borrowable), "reference book implements Borrowable");
        check(book instanceof Reservable && !((Reservable) book).isReservable(),
                "reference book should not be reservable");
    }

    private void inventoryBounds() {
        Book book = new Book(1, "Title", "Author", "1234567890", ItemCategory.BOOK, 2, 2);
        book.setAvailableCopies(3);
        check(book.getAvailableCopies() == 2, "availability exceeded total inventory");
        book.setAvailableCopies(-1);
        check(book.getAvailableCopies() == 0, "availability fell below zero");
    }

    private void unpaidFineBalance() {
        Fine fine = new Fine(1, 1, "S1", 3, 15.0, 0.0, "UNPAID", null, null);
        check(fine.isUnpaid(), "fine should be unpaid");
        check(fine.getOutstandingAmount() == 15.0, "unpaid balance incorrect");
    }

    private void partialFineBalance() {
        Fine fine = new Fine(1, 1, "S1", 3, 15.0, 5.0, "UNPAID", null, null);
        check(fine.isPartiallyPaid(), "partial payment not recognized");
        check(fine.getOutstandingAmount() == 10.0, "partial outstanding balance incorrect");
    }

    private void paidFineBalance() {
        Fine fine = new Fine(1, 1, "S1", 3, 15.0, 15.0, "PAID", LocalDate.now(), 1L);
        check(fine.isPaid(), "paid status not recognized");
        check(fine.getOutstandingAmount() == 0.0, "paid fine has outstanding balance");
    }

    private void reservationFifo() {
        LocalDate firstDate = LocalDate.of(2026, 1, 2);
        LocalDate earlierDate = LocalDate.of(2026, 1, 1);
        List<Reservation> ordered = ReservationService.orderWaitingReservations(List.of(
                new Reservation(9, "M9", 1, firstDate, "WAITING"),
                new Reservation(5, "M5", 1, earlierDate, "WAITING"),
                new Reservation(3, "M3", 1, firstDate, "WAITING")));
        check(ordered.get(0).getReservationId() == 5, "oldest date was not first");
        check(ordered.get(1).getReservationId() == 3, "reservation ID tie-break failed");
        check(ordered.get(2).getReservationId() == 9, "newer tied row was not last");
    }

    private void reservationStatuses() {
        Reservation waiting = new Reservation(1, "M1", 1, LocalDate.now(), "WAITING");
        Reservation ready = new Reservation(2, "M2", 1, LocalDate.now(), "READY");
        Reservation cancelled = new Reservation(3, "M3", 1, LocalDate.now(), "CANCELLED");
        check(waiting.isWaiting(), "WAITING state not recognized");
        check(ready.isReady(), "READY state not recognized");
        check(cancelled.isCancelled(), "CANCELLED state not recognized");
    }

    private void factoryTypes() {
        Member student = MemberFactory.createMember(MemberType.STUDENT, "S1",
                MemberStatus.ACTIVE, "S", "s@x.edu", "9876543210");
        LibraryItem book = ItemFactory.createItem("BOOK", 1, "Title", "Author",
                "1234567890", ItemCategory.BOOK, 1, 1);
        check(student instanceof StudentMember, "member factory returned wrong child type");
        check(book instanceof Book, "item factory returned wrong child type");
    }

    private void remoteAdaptersDoNotOpenDatabase() {
        new BackendServices.Authentication();
        new BackendServices.Books();
        new BackendServices.Members();
        new BackendServices.Issues();
        new BackendServices.Fines();
        new BackendServices.Reservations();
        new BackendServices.Reports();
        new BackendServices.Users();
    }

    private void expectLibraryException(Member member) throws Exception {
        try {
            member.ensureCanBorrow();
            throw new AssertionError("inactive member was allowed to borrow");
        } catch (LibraryException expected) {
            // Expected checked business-rule rejection.
        }
    }

    private void run(String name, CheckedRunnable test) {
        try {
            test.run();
            passed++;
            System.out.println("PASS: " + name);
        } catch (Throwable ex) {
            failed++;
            System.err.println("FAIL: " + name + " — " + ex.getMessage());
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @FunctionalInterface
    private interface CheckedRunnable {
        void run() throws Exception;
    }
}
