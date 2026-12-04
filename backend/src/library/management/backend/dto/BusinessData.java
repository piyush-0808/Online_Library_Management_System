package library.management.backend.dto;

import java.time.LocalDate;
import java.time.temporal.TemporalAccessor;
import java.util.Arrays;
import java.util.List;
import library.management.system.member.FacultyMember;
import library.management.system.member.Member;
import library.management.system.model.Fine;
import library.management.system.model.Issue;
import library.management.system.model.Reservation;
import library.management.system.service.IssueService;
import library.management.system.service.ReportService;

/** Safe JSON views of domain objects; persistence entities are not serialized directly. */
public final class BusinessData {
    private BusinessData() { }
    public record MemberView(String memberId, String memberType, String status, String fullName,
            String email, String phone, String department, String joinedDate,
            Long approvedBy, String approvedAt) {
        public static MemberView from(Member m) {
            return new MemberView(m.getMemberId(), m instanceof FacultyMember ? "FACULTY" : "STUDENT",
                    m.getStatus().name(), m.getFullName(), m.getEmail(), m.getPhone(),
                    m.getDepartment(), text(m.getJoinedDate()), m.getApprovedBy(), text(m.getApprovedAt()));
        }
    }
    public record IssueView(long issueId, String memberId, long bookId, String issueDate,
            String dueDate, String returnDate, String status) {
        public static IssueView from(Issue i) {
            return new IssueView(i.getIssueId(), i.getMemberId(), i.getBookId(), text(i.getIssueDate()),
                    text(i.getDueDate()), text(i.getReturnDate()), i.getStatus().name());
        }
    }
    public record ReservationView(long reservationId, String memberId, long bookId,
            String reservationDate, String status) {
        public static ReservationView from(Reservation r) {
            return new ReservationView(r.getReservationId(), r.getMemberId(), r.getBookId(),
                    text(r.getReservationDate()), r.getStatus());
        }
    }
    public record FineView(long fineId, long issueId, String memberId, int daysLate,
            double amount, double paidAmount, double outstandingAmount, String status,
            String paidAt) {
        public static FineView from(Fine f) {
            return new FineView(f.getFineId(), f.getIssueId(), f.getMemberId(), f.getDaysLate(),
                    f.getAmount(), f.getPaidAmount(), f.getOutstandingAmount(), f.getStatus(), text(f.getPaidAt()));
        }
    }
    public record ReturnView(long issueId, String memberId, long bookId, String returnDate,
            int daysLate, double fineAmount, String reservedForMemberId) {
        public static ReturnView from(IssueService.ReturnResult r) {
            return new ReturnView(r.getIssueId(), r.getMemberId(), r.getBookId(), text(r.getReturnDate()),
                    r.getDaysLate(), r.getFineAmount(), r.getReservedForMemberId());
        }
    }
    public record ReportView(String title, List<String> columns, List<List<Object>> rows) {
        public static ReportView from(ReportService.ReportTable table) {
            List<List<Object>> rows = table.rows().stream()
                    .map(row -> Arrays.stream(row).map(BusinessData::safeScalar).toList()).toList();
            return new ReportView(table.title(), table.columns(), rows);
        }
    }
    private static String text(TemporalAccessor value) { return value == null ? null : value.toString(); }
    private static Object safeScalar(Object value) {
        if (value == null) return null;
        if (value instanceof TemporalAccessor temporal) return temporal.toString();
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant().toString();
        if (value instanceof java.sql.Date date) return date.toLocalDate().toString();
        return value;
    }
}
