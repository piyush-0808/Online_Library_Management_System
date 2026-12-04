package library.management.backend.service;

import java.util.List;
import java.util.Optional;
import library.management.system.exception.LibraryException;
import library.management.system.member.Member;
import library.management.system.model.Fine;
import library.management.system.model.Issue;
import library.management.system.model.MemberStatus;
import library.management.system.model.MemberType;
import library.management.system.model.Reservation;
import library.management.system.service.IssueService;
import library.management.system.service.ReportService;

/** Narrow service facade shared by the Servlet endpoints and controlled tests. */
public interface LibraryApiOperations {
    default List<Member> members() throws LibraryException { throw unsupported(); }
    default Optional<Member> member(String id) throws LibraryException { throw unsupported(); }
    default Optional<Member> memberForUser(long userId) throws LibraryException { throw unsupported(); }
    default Member register(String username, String password, String name, String email,
            String phone, MemberType type, String department) throws LibraryException { throw unsupported(); }
    default boolean updateMember(String memberId, String name, String email, String phone,
            String department) throws LibraryException { throw unsupported(); }
    default boolean updateMemberStatus(String memberId, MemberStatus status) throws LibraryException { throw unsupported(); }
    default void rejectMember(String memberId) throws LibraryException { throw unsupported(); }
    default List<Issue> activeIssues(String memberId) throws LibraryException { throw unsupported(); }
    default List<Issue> issueHistory(String memberId) throws LibraryException { throw unsupported(); }
    default List<Issue> allActiveIssues() throws LibraryException { throw unsupported(); }
    default Issue issueBook(String memberId, long bookId, long actorId, Integer loanDays) throws LibraryException { throw unsupported(); }
    default IssueService.ReturnResult returnBook(long issueId, long actorId) throws LibraryException { throw unsupported(); }
    default List<Reservation> reservations(String memberId) throws LibraryException { throw unsupported(); }
    default Reservation reserve(String memberId, long bookId) throws LibraryException { throw unsupported(); }
    default Optional<Reservation> reservation(long id) throws LibraryException { throw unsupported(); }
    default boolean cancelReservation(long id, String memberId) throws LibraryException { throw unsupported(); }
    default boolean cancelReservationByLibrarian(long id) throws LibraryException { throw unsupported(); }
    default List<Fine> fines(String memberId) throws LibraryException { throw unsupported(); }
    default List<Fine> allFines() throws LibraryException { throw unsupported(); }
    default Optional<Fine> fine(long id) throws LibraryException { throw unsupported(); }
    default boolean payFine(long fineId, long actorId, double amount) throws LibraryException { throw unsupported(); }
    default ReportService.DashboardReport dashboard() throws LibraryException { throw unsupported(); }
    default ReportService.ReportTable report(String type, String status, String search) throws LibraryException { throw unsupported(); }

    private static UnsupportedOperationException unsupported() {
        return new UnsupportedOperationException("Operation is not configured.");
    }
}
