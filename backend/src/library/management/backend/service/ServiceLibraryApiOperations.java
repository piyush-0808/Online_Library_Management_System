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
import library.management.system.service.FineService;
import library.management.system.service.IssueService;
import library.management.system.service.MemberService;
import library.management.system.service.ReportService;
import library.management.system.service.ReservationService;
import library.management.system.service.UserService;

/** Production facade delegates all rules and persistence to the existing services. */
public final class ServiceLibraryApiOperations implements LibraryApiOperations {
    private final MemberService members = new MemberService();
    private final UserService users = new UserService();
    private final IssueService issues = new IssueService();
    private final ReservationService reservations = new ReservationService();
    private final FineService fines = new FineService();
    private final ReportService reports = new ReportService();

    @Override public List<Member> members() throws LibraryException { return members.findAll(); }
    @Override public Optional<Member> member(String id) throws LibraryException { return members.findById(id); }
    @Override public Optional<Member> memberForUser(long id) throws LibraryException { return members.findByUserId(id); }
    @Override public Member register(String username, String password, String name, String email,
            String phone, MemberType type, String department) throws LibraryException {
        return members.registerMember(username, password, name, email, phone, type, department);
    }
    @Override public boolean updateMember(String id, String name, String email, String phone,
            String department) throws LibraryException {
        return members.updateProfile(id, name, email, phone, department);
    }
    @Override public boolean updateMemberStatus(String id, MemberStatus status) throws LibraryException {
        if (status == MemberStatus.ACTIVE) {
            Optional<Member> current = members.findById(id);
            if (current.isPresent() && current.get().getStatus() == MemberStatus.PENDING) {
                members.approveMember(id, library.management.system.service.AuthorizationContext.authenticatedUserId());
                return true;
            }
        }
        return members.updateStatus(id, status);
    }
    @Override public void rejectMember(String id) throws LibraryException { members.rejectMember(id); }
    @Override public List<Issue> activeIssues(String id) throws LibraryException { return issues.getActiveIssuesByMemberId(id); }
    @Override public List<Issue> issueHistory(String id) throws LibraryException { return issues.getIssuesByMember(id); }
    @Override public List<Issue> allActiveIssues() throws LibraryException { return issues.getActiveIssues(); }
    @Override public Issue issueBook(String memberId, long bookId, long actorId, Integer days) throws LibraryException {
        return days == null ? issues.issueBook(memberId, bookId, actorId)
                : issues.issueBook(memberId, bookId, actorId, days);
    }
    @Override public IssueService.ReturnResult returnBook(long id, long actorId) throws LibraryException {
        return issues.returnBook(id, actorId);
    }
    @Override public List<Reservation> reservations(String id) throws LibraryException { return id == null ? reservations.findAll() : reservations.findByMemberId(id); }
    @Override public Reservation reserve(String memberId, long bookId) throws LibraryException { return reservations.reserveBook(memberId, bookId); }
    @Override public Optional<Reservation> reservation(long id) throws LibraryException { return reservations.findById(id); }
    @Override public boolean cancelReservation(long id, String memberId) throws LibraryException { return reservations.cancelReservation(id, memberId); }
    @Override public boolean cancelReservationByLibrarian(long id) throws LibraryException { return reservations.cancelReservationByLibrarian(id); }
    @Override public List<Fine> fines(String id) throws LibraryException { return fines.findByMemberId(id); }
    @Override public List<Fine> allFines() throws LibraryException { return fines.findAll(); }
    @Override public Optional<Fine> fine(long id) throws LibraryException { return fines.findById(id); }
    @Override public boolean payFine(long id, long actorId, double amount) throws LibraryException { return fines.payFine(id, actorId, amount); }
    @Override public ReportService.DashboardReport dashboard() throws LibraryException { return reports.getDashboardReport(); }
    @Override public ReportService.ReportTable report(String type, String status, String search) throws LibraryException {
        return reports.getDetailedReport(type, status, search);
    }
}
