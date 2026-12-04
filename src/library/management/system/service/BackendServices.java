package library.management.system.service;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import library.management.system.exception.AuthenticationException;
import library.management.system.exception.DatabaseException;
import library.management.system.exception.DuplicateRecordException;
import library.management.system.exception.InvalidInputException;
import library.management.system.exception.LibraryException;
import library.management.system.item.Book;
import library.management.system.item.LibraryItem;
import library.management.system.item.ReferenceBook;
import library.management.system.member.FacultyMember;
import library.management.system.member.Member;
import library.management.system.member.MemberFactory;
import library.management.system.model.Fine;
import library.management.system.model.Issue;
import library.management.system.model.IssueStatus;
import library.management.system.model.MemberStatus;
import library.management.system.model.MemberType;
import library.management.system.model.Reservation;
import library.management.system.model.Role;
import library.management.system.model.User;
import library.management.system.service.ReportService.DashboardReport;
import library.management.system.service.ReportService.ReportTable;

/** Desktop-side service adapters. They preserve Swing's existing service-shaped API while
 * sending migrated operations to the authenticated Servlet backend over HTTP. */
public final class BackendServices {
    private static final Gson JSON = new Gson();
    private static final BackendHttpClient HTTP = BackendHttpClient.getDefault();
    private BackendServices() { }

    public static final class Authentication extends AuthenticationService {
        public Authentication() { super(true); }
        @Override public User authenticate(String username, char[] password)
                throws AuthenticationException, DatabaseException {
            return HTTP.login(username, password);
        }
        @Override public User authenticate(String username, String password)
                throws AuthenticationException, DatabaseException {
            char[] chars = password == null ? null : password.toCharArray();
            try { return authenticate(username, chars); }
            finally { if (chars != null) java.util.Arrays.fill(chars, '\0'); }
        }
        @Override public Member loadMemberProfile(User user) throws AuthenticationException, DatabaseException {
            if (user == null || user.getRole() != Role.MEMBER) throw new AuthenticationException("The authenticated user is not a member.");
            MemberData member = HTTP.get("/api/me", MeData.class).member();
            if (member == null) throw new AuthenticationException("Member profile is unavailable.");
            return member.toMember();
        }
    }

    public static final class Books extends BookService {
        public Books() { super(true); }
        @Override public List<LibraryItem> findAll() throws DatabaseException { return books(HTTP.get("/api/books")); }
        @Override public List<LibraryItem> search(String q) throws DatabaseException {
            return books(HTTP.get("/api/books?q=" + enc(q == null ? "" : q)));
        }
        @Override public Optional<LibraryItem> findBookById(int id) throws DatabaseException {
            try { return Optional.of(book(HTTP.get("/api/books/" + id, BookData.class))); }
            catch (BackendHttpException ex) { if (ex.getStatusCode() == 404) return Optional.empty(); throw ex; }
        }
        @Override public LibraryItem addBook(String isbn,String title,String author,String category,int year,int copies,int available,String publisher,String description)
                throws InvalidInputException,DuplicateRecordException,DatabaseException {
            try { return book(HTTP.send("POST","/api/books",new BookRequest(isbn,title,author,category,year,copies,"BOOK",publisher,description),BookData.class)); }
            catch (BackendHttpException ex) { throwBookError(ex); throw new AssertionError(); }
        }
        @Override public LibraryItem addReferenceBook(String isbn,String title,String author,String category,int year,int copies,String publisher,String description)
                throws InvalidInputException,DuplicateRecordException,DatabaseException {
            try { return book(HTTP.send("POST","/api/books",new BookRequest(isbn,title,author,category,year,copies,"REFERENCE_BOOK",publisher,description),BookData.class)); }
            catch (BackendHttpException ex) { throwBookError(ex); throw new AssertionError(); }
        }
        @Override public boolean updateBook(LibraryItem item) throws InvalidInputException,DuplicateRecordException,DatabaseException {
            try { HTTP.send("PUT","/api/books/"+item.getItemId(),bookRequest(item)); return true; }
            catch (BackendHttpException ex) { throwBookError(ex); throw new AssertionError(); }
        }
        @Override public boolean delete(int id) throws InvalidInputException,DatabaseException {
            try { HTTP.send("DELETE","/api/books/"+id,null); return true; }
            catch (BackendHttpException ex) { throwMemberError(ex); return false; }
        }
        @Override public boolean isbnExists(String isbn) throws DatabaseException {
            String key=isbn==null?"":isbn.replace("-","").replace(" ","");
            return findAll().stream().anyMatch(b -> b.getIsbn()!=null && b.getIsbn().replace("-","").replace(" ","").equalsIgnoreCase(key));
        }
        private static BookRequest bookRequest(LibraryItem b) { return new BookRequest(b.getIsbn(),b.getTitle(),b.getAuthor(),b.getCategory().name(),b.getPublicationYear(),b.getTotalCopies(),b.getItemType(),b.getPublisher(),b.getDescription()); }
    }

    public static final class Members extends MemberService {
        public Members() { super(true); }
        @Override public List<Member> findAll() throws DatabaseException,InvalidInputException { return members(HTTP.get("/api/members")); }
        @Override public List<Member> findByStatus(MemberStatus status) throws DatabaseException,InvalidInputException { return findAll().stream().filter(m->m.getStatus()==status).toList(); }
        @Override public Optional<Member> findById(String id) throws DatabaseException,InvalidInputException {
            try { return Optional.of(HTTP.get("/api/members/"+enc(id),MemberData.class).toMember()); }
            catch(BackendHttpException ex){ if(ex.getStatusCode()==404)return Optional.empty();throw ex; }
        }
        @Override public Optional<Member> findByUserId(long id) throws DatabaseException,InvalidInputException {
            MeData me=HTTP.get("/api/me",MeData.class); return Optional.ofNullable(me.member()).map(MemberData::toMember);
        }
        @Override public boolean updateProfile(String id,String name,String email,String phone,String department) throws DatabaseException,InvalidInputException {
            HTTP.send("PUT","/api/members/"+enc(id),new MemberProfile(name,email,phone,department)); return true;
        }
        @Override public Member registerMember(String username,String password,String fullName,String email,String phone,MemberType type,String department)
                throws InvalidInputException,DuplicateRecordException,DatabaseException {
            try{return HTTP.send("POST","/api/members",new Registration(username,password,fullName,email,phone,type.name(),department),MemberData.class).toMember();}
            catch(BackendHttpException ex){throwBookError(ex);throw new AssertionError();}
        }
        @Override public void approveMember(String id,long actor) throws InvalidInputException,DatabaseException {
            try{HTTP.send("PATCH","/api/members/"+enc(id)+"/status",new StatusRequest("ACTIVE"));}catch(BackendHttpException ex){throwMemberError(ex);throw new AssertionError();}
        }
        @Override public void rejectMember(String id) throws InvalidInputException,DatabaseException {
            try{HTTP.send("PATCH","/api/members/"+enc(id)+"/status",new StatusRequest("REJECTED"));}catch(BackendHttpException ex){throwMemberError(ex);throw new AssertionError();}
        }
        @Override public boolean updateStatus(String id,MemberStatus status) throws InvalidInputException,DatabaseException {
            try{HTTP.send("PATCH","/api/members/"+enc(id)+"/status",new StatusRequest(status.name()));return true;}catch(BackendHttpException ex){throwMemberError(ex);return false;}
        }
    }

    public static final class Issues extends IssueService {
        public Issues() { super(true); }
        @Override public List<Issue> getActiveIssues() throws DatabaseException,InvalidInputException { return issues(HTTP.get("/api/issues")); }
        @Override public List<Issue> getActiveIssuesByMemberId(String id) throws DatabaseException,InvalidInputException { return issues(HTTP.get("/api/me/issues")); }
        @Override public List<Issue> getIssuesByMember(String id) throws DatabaseException,InvalidInputException {
            User u=AuthenticatedSession.currentUser();
            return issues(HTTP.get(u!=null&&u.getRole()==Role.LIBRARIAN?"/api/issues?memberId="+enc(id):"/api/me/history"));
        }
        @Override public int refreshOverdueStatusesByMemberId(String id) { return 0; }
        @Override public int refreshOverdueStatuses() { return 0; }
        @Override public Issue issueBook(String member,long book,long actor,int days) throws LibraryException {
            IssueData row=HTTP.send("POST","/api/issues",new IssueRequest(member,Long.toString(book),days),IssueData.class); return row.toIssue();
        }
        @Override public ReturnResult returnBook(long id,long actor) throws LibraryException {
            ReturnData row=HTTP.send("POST","/api/issues/"+id+"/return",null,ReturnData.class);
            return new ReturnResult(row.issueId(),row.memberId(),row.bookId(),date(row.returnDate()),row.daysLate(),row.fineAmount(),row.reservedForMemberId());
        }
    }

    public static final class Reservations extends ReservationService {
        public Reservations() { super(true); }
        @Override public List<Reservation> findAll() throws DatabaseException,InvalidInputException { return reservations(HTTP.get("/api/reservations")); }
        @Override public List<Reservation> findByMemberId(String id) throws DatabaseException,InvalidInputException {
            User u=AuthenticatedSession.currentUser();
            return u!=null&&u.getRole()==Role.LIBRARIAN?findAll().stream().filter(r->r.getMemberId().equals(id)).toList():reservations(HTTP.get("/api/me/reservations"));
        }
        @Override public List<Reservation> getWaitingQueue(long bookId) throws DatabaseException,InvalidInputException { return findAll().stream().filter(r->r.getBookId()==bookId&&r.isWaiting()).sorted(java.util.Comparator.comparing(Reservation::getReservationDate).thenComparingLong(Reservation::getReservationId)).toList(); }
        @Override public Reservation reserveBook(String member,long book) throws LibraryException { return HTTP.send("POST","/api/me/reservations",new IdRequest(Long.toString(book)),ReservationData.class).toReservation(); }
        @Override public boolean cancelReservation(long id,String member) throws LibraryException { HTTP.send("DELETE","/api/reservations/"+id,null);return true; }
        @Override public boolean cancelReservationByLibrarian(long id) throws LibraryException { HTTP.send("DELETE","/api/reservations/"+id,null);return true; }
    }

    public static final class Fines extends FineService {
        public Fines() { super(true); }
        @Override public List<Fine> findAll() throws DatabaseException,InvalidInputException { return fines(HTTP.get("/api/fines")); }
        @Override public List<Fine> findByMemberId(String id) throws DatabaseException,InvalidInputException {
            User u=AuthenticatedSession.currentUser();
            return u!=null&&u.getRole()==Role.LIBRARIAN?findAll().stream().filter(f->f.getMemberId().equals(id)).toList():fines(HTTP.get("/api/me/fines"));
        }
        @Override public List<Fine> findUnpaidByMemberId(String id) throws DatabaseException,InvalidInputException { return findByMemberId(id).stream().filter(f->f.getOutstandingAmount()>0).toList(); }
        @Override public Optional<Fine> findByIssueId(long issue) throws DatabaseException,InvalidInputException { return findAll().stream().filter(f->f.getIssueId()==issue).findFirst(); }
        @Override public int refreshOverdueFinesForMember(String id) { return 0; }
        @Override public boolean payFine(long id,long actor) throws DatabaseException,InvalidInputException {
            Fine f=fines(HTTP.get("/api/fines")).stream().filter(row->row.getFineId()==id).findFirst()
                    .orElseThrow(()->new InvalidInputException("Fine record was not found."));
            return payFine(id,actor,f.getOutstandingAmount());
        }
        @Override public boolean payFine(long id,long actor,double amount) throws DatabaseException,InvalidInputException { HTTP.send("POST","/api/fines/"+id+"/payments",new AmountRequest(amount));return true; }
    }

    public static final class Reports extends ReportService {
        public Reports() { super(true); }
        @Override public DashboardReport getDashboardReport() throws DatabaseException,InvalidInputException {
            return HTTP.get("/api/reports/dashboard",DashboardData.class).toReport();
        }
        @Override public ReportTable getDetailedReport(String type,String status,String search) throws DatabaseException,InvalidInputException {
            String route; String query="";
            if("CURRENTLY_ISSUED".equals(type)||"OVERDUE".equals(type)){route="/api/reports/circulation";query="?status="+enc(type)+"&q="+enc(search==null?"":search);}
            else if("FINE_COLLECTION".equals(type)){route="/api/reports/fines";query="?status="+enc(status==null?"ALL":status)+"&q="+enc(search==null?"":search);}
            else if("INVENTORY_BY_CATEGORY".equals(type)) {
                java.util.Map<String,Long> counts=new java.util.TreeMap<>();
                for(LibraryItem item:new Books().findAll()) counts.merge(item.getCategory().getDisplayName(),1L,Long::sum);
                return new ReportTable("Inventory by Category",List.of("Category","Titles"),counts.entrySet().stream().map(e->new Object[]{e.getKey(),e.getValue()}).toList());
            } else if("FINE_TOTALS".equals(type)) {
                java.util.Map<String,Double> totals=new java.util.TreeMap<>();
                for(Fine f:new Fines().findAll()){totals.merge("PAID",f.getPaidAmount(),Double::sum);totals.merge("UNPAID",f.getOutstandingAmount(),Double::sum);}
                return new ReportTable("Fine Totals by Status",List.of("Status","Amount"),totals.entrySet().stream().map(e->new Object[]{e.getKey(),e.getValue()}).toList());
            } else throw new IllegalArgumentException("This report is not available through the backend.");
            ReportData d=HTTP.get(route+query,ReportData.class);return d.toTable();
        }
    }

    public static final class Users extends UserService {
        public Users() { super(true); }
        @Override public boolean updateProfile(long id,String name,String email,String phone) throws DatabaseException,InvalidInputException { HTTP.send("PUT","/api/me",new ProfileRequest(name,email,phone));return true; }
        @Override public boolean changePassword(long id,String current,String replacement) throws DatabaseException,InvalidInputException,DuplicateRecordException { HTTP.send("PATCH","/api/me",new PasswordRequest(current,replacement));return true; }
    }

    private static List<LibraryItem> books(com.google.gson.JsonElement json){List<LibraryItem> out=new ArrayList<>();for(BookData d:JSON.fromJson(json,BookData[].class))out.add(book(d));return out;}
    private static LibraryItem book(BookData d){var category=library.management.system.model.ItemCategory.valueOf(d.category());LibraryItem b="REFERENCE_BOOK".equals(d.itemType())?new ReferenceBook(d.bookId(),d.title(),d.author(),d.isbn(),category,d.totalCopies(),d.availableCopies()):new Book(d.bookId(),d.title(),d.author(),d.isbn(),category,d.totalCopies(),d.availableCopies());b.setPublisher(d.publisher());b.setPublicationYear(d.publicationYear());b.setDescription(d.description());return b;}
    private static List<Member> members(com.google.gson.JsonElement j){List<Member> out=new ArrayList<>();for(MemberData d:JSON.fromJson(j,MemberData[].class))out.add(d.toMember());return out;}
    private static List<Issue> issues(com.google.gson.JsonElement j){List<Issue> out=new ArrayList<>();for(IssueData d:JSON.fromJson(j,IssueData[].class))out.add(d.toIssue());return out;}
    private static List<Reservation> reservations(com.google.gson.JsonElement j){List<Reservation> out=new ArrayList<>();for(ReservationData d:JSON.fromJson(j,ReservationData[].class))out.add(d.toReservation());return out;}
    private static List<Fine> fines(com.google.gson.JsonElement j){List<Fine> out=new ArrayList<>();for(FineData d:JSON.fromJson(j,FineData[].class))out.add(d.toFine());return out;}
    private static LocalDate date(String d){return d==null||d.isBlank()?null:LocalDate.parse(d.substring(0,10));}
    private static String enc(String s){return URLEncoder.encode(s==null?"":s,StandardCharsets.UTF_8);}
    private static void throwBookError(BackendHttpException e) throws InvalidInputException,DuplicateRecordException,DatabaseException {
        if(e.getStatusCode()==409)throw new DuplicateRecordException(e.getMessage());
        if(e.getStatusCode()==400||e.getStatusCode()==403||e.getStatusCode()==404)throw new InvalidInputException(e.getMessage());
        throw e;
    }
    private static void throwMemberError(BackendHttpException e) throws InvalidInputException,DatabaseException {
        if(e.getStatusCode()<500)throw new InvalidInputException(e.getMessage());
        throw e;
    }

    private record BookRequest(String isbn,String title,String author,String category,Integer publicationYear,Integer totalCopies,String itemType,String publisher,String description){}
    private record Registration(String username,String password,String fullName,String email,String phone,String memberType,String department){}
    private record MemberProfile(String fullName,String email,String phone,String department){}
    private record StatusRequest(String status){} private record IssueRequest(String memberId,String bookId,Integer loanDays){}
    private record IdRequest(String bookId){} private record AmountRequest(double amount){}
    private record ProfileRequest(String fullName,String email,String phone){} private record PasswordRequest(String currentPassword,String newPassword){}
    private record BookData(int bookId,String isbn,String title,String author,String category,int publicationYear,int totalCopies,int availableCopies,String publisher,String description,String itemType){}
    private record MemberData(String memberId,String memberType,String status,String fullName,String email,String phone,String department,String joinedDate,Long approvedBy,String approvedAt){Member toMember(){Member m=MemberFactory.createMember(MemberType.valueOf(memberType),memberId,MemberStatus.valueOf(status),fullName,email,phone);m.setDepartment(department);m.setJoinedDate(date(joinedDate));m.setApprovedBy(approvedBy);m.setApprovedAt(date(approvedAt));return m;}}
    private record MeData(Object user,String csrfToken,String memberId,MemberData member){}
    private record IssueData(long issueId,String memberId,long bookId,String issueDate,String dueDate,String returnDate,String status){Issue toIssue(){return new Issue(issueId,memberId,bookId,date(issueDate),date(dueDate),date(returnDate),IssueStatus.valueOf(status),0,null);}}
    private record ReturnData(long issueId,String memberId,long bookId,String returnDate,int daysLate,double fineAmount,String reservedForMemberId){}
    private record ReservationData(long reservationId,String memberId,long bookId,String reservationDate,String status){Reservation toReservation(){return new Reservation(reservationId,memberId,bookId,date(reservationDate),status);}}
    private record FineData(long fineId,long issueId,String memberId,int daysLate,double amount,double paidAmount,double outstandingAmount,String status,String paidAt){Fine toFine(){return new Fine(fineId,issueId,memberId,daysLate,amount,paidAmount,status,date(paidAt),null);}}
    private record DashboardData(int totalBooks,int totalCopies,int availableCopies,int totalMembers,int activeMembers,int pendingMembers,int blockedMembers,int activeIssues,int overdueIssues,int returnedIssues,double unpaidFines,double paidFines,int unpaidFineCount,int totalReservations,int waitingReservations,int fulfilledReservations,int cancelledReservations){DashboardReport toReport(){return DashboardReport.fromApi(totalBooks,totalCopies,availableCopies,totalMembers,activeMembers,pendingMembers,blockedMembers,activeIssues,overdueIssues,returnedIssues,unpaidFines,paidFines,unpaidFineCount,totalReservations,waitingReservations,fulfilledReservations,cancelledReservations);}}
    private record ReportData(String title,List<String> columns,List<List<Object>> rows){ReportTable toTable(){List<Object[]> values=rows.stream().map(r->r.toArray()).toList();return new ReportTable(title,columns,values);}}
}
