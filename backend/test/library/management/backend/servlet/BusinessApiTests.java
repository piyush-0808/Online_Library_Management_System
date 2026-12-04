package library.management.backend.servlet;

import com.google.gson.Gson;
import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.BufferedReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import library.management.backend.auth.AccountRepository;
import library.management.backend.auth.BackendAuthorizationService;
import library.management.backend.auth.BackendPrincipal;
import library.management.backend.auth.BackendSession;
import library.management.backend.dto.BusinessData;
import library.management.backend.service.LibraryApiOperations;
import library.management.system.exception.LibraryException;
import library.management.system.exception.MemberBlockedException;
import library.management.system.member.Member;
import library.management.system.member.StudentMember;
import library.management.system.model.Fine;
import library.management.system.model.Issue;
import library.management.system.model.IssueStatus;
import library.management.system.model.MemberStatus;
import library.management.system.model.MemberType;
import library.management.system.model.Reservation;
import library.management.system.model.Role;
import library.management.system.model.User;
import library.management.system.service.AuthorizationContext;
import library.management.system.service.IssueService;

/** Focused servlet tests with in-memory operation and account doubles. */
public final class BusinessApiTests {
    private static int passed;
    private static int failed;
    private BusinessApiTests() { }

    public static void main(String[] args) {
        run();
        if (failed != 0) System.exit(1);
    }
    public static void run() {
        check("member issues are scoped to session member", () -> {
            FakeOps ops = new FakeOps();
            Resp r = invoke(new Issues(Role.MEMBER, 22, ops), "GET", "/api/me", "/issues", null, Role.MEMBER, 22);
            return r.status == 200 && "M22".equals(ops.lastMemberId)
                    && !r.body().contains("M23");
        });
        check("members can read their own profile only", () -> {
            FakeOps ops = new FakeOps();
            Resp own = invoke(new Members(Role.MEMBER, 22, ops), "GET", "/api/members", "/M22", null, Role.MEMBER, 22);
            Resp other = invoke(new Members(Role.MEMBER, 22, ops), "GET", "/api/members", "/M23", null, Role.MEMBER, 22);
            return own.status == 200 && other.status == 403;
        });
        check("public registration creates a pending member", () -> {
            FakeOps ops = new FakeOps();
            Resp r = invoke(new Members(null, 0, ops), "POST", "/api/members", null,
                    "{\"username\":\"newuser\",\"password\":\"secret1\",\"fullName\":\"New User\",\"email\":\"new@example.test\",\"phone\":\"1234567890\",\"memberType\":\"STUDENT\",\"department\":\"CSE\"}", null, 0);
            return r.status == 201 && r.body().contains("PENDING");
        });
        check("librarian sees administrative issues; member is denied", () -> {
            FakeOps ops = new FakeOps();
            Resp admin = invoke(new Issues(Role.LIBRARIAN, 11, ops), "GET", "/api/issues", "/", null, Role.LIBRARIAN, 11);
            Resp member = invoke(new Issues(Role.MEMBER, 22, ops), "GET", "/api/issues", "/", null, Role.MEMBER, 22);
            return admin.status == 200 && member.status == 403;
        });
        check("issue and return require librarian; actor comes from session", () -> {
            FakeOps ops = new FakeOps();
            Resp denied = invoke(new Issues(Role.MEMBER, 22, ops), "POST", "/api/issues", "/", issueJson(), Role.MEMBER, 22);
            Resp issued = invoke(new Issues(Role.LIBRARIAN, 11, ops), "POST", "/api/issues", "/", issueJson(), Role.LIBRARIAN, 11);
            Resp returned = invoke(new Issues(Role.LIBRARIAN, 11, ops), "POST", "/api/issues", "/8/return", null, Role.LIBRARIAN, 11);
            return denied.status == 403 && issued.status == 201 && returned.status == 200
                    && ops.actorId == 11;
        });
        check("member reservation uses session member and skips ineligible members", () -> {
            FakeOps ops = new FakeOps();
            Resp created = invoke(new Reservations(Role.MEMBER, 22, ops), "POST", "/api/me/reservations", null,
                    "{\"bookId\":\"4\",\"memberId\":\"M23\"}", Role.MEMBER, 22);
            ops.ineligible = true;
            Resp blocked = invoke(new Reservations(Role.MEMBER, 22, ops), "POST", "/api/me/reservations", null,
                    "{\"bookId\":\"4\"}", Role.MEMBER, 22);
            return created.status == 201 && "M22".equals(ops.lastMemberId)
                    && blocked.status == 403;
        });
        check("member cannot cancel another member reservation", () -> {
            FakeOps ops = new FakeOps();
            ops.reservation = new Reservation(8, "M23", 4, LocalDate.now(), "WAITING");
            Resp r = invoke(new Reservations(Role.MEMBER, 22, ops), "DELETE", "/api/reservations", "/8", null, Role.MEMBER, 22);
            return r.status == 403 && !ops.cancelled;
        });
        check("fine payments are librarian-only and return partial/full balances", () -> {
            FakeOps ops = new FakeOps();
            Resp denied = invoke(new Fines(Role.MEMBER, 22, ops), "POST", "/api/fines", "/1/payments", "{\"amount\":2.5}", Role.MEMBER, 22);
            Resp partial = invoke(new Fines(Role.LIBRARIAN, 11, ops), "POST", "/api/fines", "/1/payments", "{\"amount\":2.5}", Role.LIBRARIAN, 11);
            Resp full = invoke(new Fines(Role.LIBRARIAN, 11, ops), "POST", "/api/fines", "/1/payments", "{\"amount\":2.5}", Role.LIBRARIAN, 11);
            return denied.status == 403 && partial.status == 200 && partial.body().contains("2.5")
                    && full.status == 200 && full.body().contains("0.0") && ops.actorId == 11;
        });
        check("reports are librarian-only", () -> {
            FakeOps ops = new FakeOps();
            Resp member = invoke(new Reports(Role.MEMBER, 22, ops), "GET", "/api/reports", "/circulation", null, Role.MEMBER, 22);
            Resp librarian = invoke(new Reports(Role.LIBRARIAN, 11, ops), "GET", "/api/reports", "/circulation", null, Role.LIBRARIAN, 11);
            return member.status == 403 && librarian.status == 200;
        });
        check("invalid IDs, malformed JSON and missing records are rejected", () -> {
            FakeOps ops = new FakeOps();
            Resp invalid = invoke(new Reservations(Role.MEMBER, 22, ops), "POST", "/api/me/reservations", null, "{\"bookId\":\"0\"}", Role.MEMBER, 22);
            Resp malformed = invoke(new Fines(Role.LIBRARIAN, 11, ops), "POST", "/api/fines", "/1/payments", "{bad", Role.LIBRARIAN, 11);
            Resp missing = invoke(new Reservations(Role.LIBRARIAN, 11, ops), "DELETE", "/api/reservations", "/999", null, Role.LIBRARIAN, 11);
            return invalid.status == 400 && malformed.status == 400 && missing.status == 404;
        });
        check("concurrent principals remain isolated", () -> concurrent());
        System.out.println("Business API tests: " + (passed + failed) + ", passed: " + passed + ", failed: " + failed);
        if (failed != 0) throw new AssertionError("Business API tests failed.");
    }

    private static void check(String name, Check check) {
        try { if (!check.run()) throw new AssertionError(); passed++; System.out.println("PASS: " + name); }
        catch (Throwable e) { failed++; System.out.println("FAIL: " + name); }
    }
    private static boolean concurrent() throws Exception {
        return SecurityTestsContext.checkConcurrent();
    }
    private static String issueJson() { return "{\"memberId\":\"M23\",\"bookId\":\"4\",\"loanDays\":12}"; }

    private static Resp invoke(ScopedApiServlet servlet, String method, String servletPath,
            String pathInfo, String body, Role role, long userId) throws Exception {
        Session s = new Session();
        if (role != null) s.values.put(BackendSession.PRINCIPAL_ATTRIBUTE, new BackendPrincipal(userId, role));
        Req req = new Req(method, servletPath, pathInfo, body, s);
        Resp resp = new Resp();
        ServletContext context = (ServletContext) Proxy.newProxyInstance(ServletContext.class.getClassLoader(),
                new Class<?>[]{ServletContext.class}, (p, m, a) -> defaultValue(m.getReturnType()));
        ServletConfig config = (ServletConfig) Proxy.newProxyInstance(ServletConfig.class.getClassLoader(),
                new Class<?>[]{ServletConfig.class}, (p, m, a) -> "getServletContext".equals(m.getName()) ? context : defaultValue(m.getReturnType()));
        servlet.init(config);
        servlet.service(req.proxy, resp.proxy);
        return resp;
    }
    private static Object defaultValue(Class<?> c) {
        if (!c.isPrimitive()) return null;
        if (c == boolean.class) return false; if (c == int.class) return 0; if (c == long.class) return 0L;
        if (c == double.class) return 0d; if (c == float.class) return 0f; if (c == short.class) return (short)0;
        if (c == byte.class) return (byte)0; if (c == char.class) return '\0'; return null;
    }
    @FunctionalInterface private interface Check { boolean run() throws Exception; }

    private static final class TestServlets {
        static BackendAuthorizationService auth() {
            return new BackendAuthorizationService(new AccountRepository() {
                @Override public Optional<User> findUserById(long id) {
                    if (id == 11) return Optional.of(user(id, Role.LIBRARIAN));
                    if (id == 22 || id == 23) return Optional.of(user(id, Role.MEMBER));
                    return Optional.empty();
                }
                @Override public Optional<Member> findMemberByUserId(long id) {
                    return id == 22 || id == 23 ? Optional.of(member(id)) : Optional.empty();
                }
            });
        }
        static User user(long id, Role role) { return new User(id, "u" + id, null, null, null, 0,
                role, MemberStatus.ACTIVE, "Test", "test" + id + "@example.test", "1234567890"); }
        static Member member(long id) { return new StudentMember(id == 22 ? "M22" : "M23",
                MemberStatus.ACTIVE, "Student", "s" + id + "@example.test", "1234567890"); }
    }
    private static final class Members extends MemberServlet {
        Members(Role r, long id, LibraryApiOperations ops) { super(TestServlets.auth(), ops); this.r=r; this.id=id; }
        final Role r; final long id;
        @Override protected <T> T withPrincipalScope(BackendPrincipal p, library.management.system.service.AuthorizationService.AuthenticatedWork<T> work) throws LibraryException {
            return AuthorizationContext.withPrincipal(p.userId(), p.role(), work::run);
        }
    }
    private static final class Issues extends IssueServlet {
        Issues(Role r,long id,LibraryApiOperations ops){super(TestServlets.auth(),ops);}
        @Override protected <T> T withPrincipalScope(BackendPrincipal p, library.management.system.service.AuthorizationService.AuthenticatedWork<T> work)throws LibraryException{return AuthorizationContext.withPrincipal(p.userId(),p.role(),work::run);}
    }
    private static final class Reservations extends ReservationServlet {
        Reservations(Role r,long id,LibraryApiOperations ops){super(TestServlets.auth(),ops);}
        @Override protected <T> T withPrincipalScope(BackendPrincipal p, library.management.system.service.AuthorizationService.AuthenticatedWork<T> work)throws LibraryException{return AuthorizationContext.withPrincipal(p.userId(),p.role(),work::run);}
    }
    private static final class Fines extends FineServlet {
        Fines(Role r,long id,LibraryApiOperations ops){super(TestServlets.auth(),ops);}
        @Override protected <T> T withPrincipalScope(BackendPrincipal p, library.management.system.service.AuthorizationService.AuthenticatedWork<T> work)throws LibraryException{return AuthorizationContext.withPrincipal(p.userId(),p.role(),work::run);}
    }
    private static final class Reports extends ReportServlet {
        Reports(Role r,long id,LibraryApiOperations ops){super(TestServlets.auth(),ops);}
        @Override protected <T> T withPrincipalScope(BackendPrincipal p, library.management.system.service.AuthorizationService.AuthenticatedWork<T> work)throws LibraryException{return AuthorizationContext.withPrincipal(p.userId(),p.role(),work::run);}
    }
    private static final class FakeOps implements LibraryApiOperations {
        String lastMemberId; long actorId; boolean ineligible; boolean cancelled; int payments;
        Reservation reservation;
        final Fine paymentFine = new Fine(1,2,"M22",1,5.0,0,"UNPAID",null,null);
        @Override public Optional<Member> memberForUser(long userId) { return Optional.of(TestServlets.member(userId)); }
        @Override public Member register(String username,String password,String name,String email,String phone,MemberType type,String department) {
            return new StudentMember("M24", MemberStatus.PENDING, name, email, phone);
        }
        @Override public Optional<Member> member(String id) { return Optional.ofNullable("M22".equals(id) ? TestServlets.member(22) : "M23".equals(id) ? TestServlets.member(23) : null); }
        @Override public List<Member> members() { return List.of(TestServlets.member(22), TestServlets.member(23)); }
        @Override public List<Issue> activeIssues(String id) { lastMemberId=id; return List.of(new Issue(1,id,2,LocalDate.now(),LocalDate.now().plusDays(2),null,IssueStatus.ISSUED,11,null)); }
        @Override public List<Issue> issueHistory(String id) { lastMemberId=id; return activeIssues(id); }
        @Override public List<Issue> allActiveIssues() { return activeIssues("M23"); }
        @Override public Issue issueBook(String memberId,long bookId,long actor,Integer days){actorId=actor;lastMemberId=memberId;return new Issue(2,memberId,bookId,LocalDate.now(),LocalDate.now().plusDays(days),null,IssueStatus.ISSUED,actor,null);}
        @Override public IssueService.ReturnResult returnBook(long id,long actor){actorId=actor;return new IssueService.ReturnResult(id,"M23",4,LocalDate.now(),0,0,null);}
        @Override public List<Reservation> reservations(String id){lastMemberId=id;return List.of();}
        @Override public Reservation reserve(String id,long book) throws LibraryException {lastMemberId=id;if(ineligible)throw new MemberBlockedException("Member cannot reserve.");return new Reservation(9,id,book,LocalDate.now(),"WAITING");}
        @Override public Optional<Reservation> reservation(long id){return Optional.ofNullable(reservation);}
        @Override public boolean cancelReservation(long id,String memberId){lastMemberId=memberId;cancelled=reservation!=null&&reservation.getMemberId().equals(memberId);return cancelled;}
        @Override public boolean cancelReservationByLibrarian(long id){cancelled=reservation!=null;return cancelled;}
        @Override public List<Fine> allFines(){return List.of(fine());}
        @Override public List<Fine> fines(String id){lastMemberId=id;return List.of(fine());}
        @Override public Optional<Fine> fine(long id){return Optional.of(fine());}
        @Override public boolean payFine(long id,long actor,double amount){actorId=actor;Fine f=fine();if(amount>f.getOutstandingAmount())return false;f.setPaidAmount(f.getPaidAmount()+amount);payments++;if(f.getOutstandingAmount()==0)f.setStatus("PAID");return true;}
        private Fine fine(){return paymentFine;}
        @Override public library.management.system.service.ReportService.ReportTable report(String type,String status,String search){return new library.management.system.service.ReportService.ReportTable("Test",List.of("Column"),java.util.Collections.singletonList(new Object[]{"data"}));}
    }

    private static final class Session implements InvocationHandler {
        final Map<String,Object> values=new HashMap<>(); final HttpSession proxy=(HttpSession)Proxy.newProxyInstance(HttpSession.class.getClassLoader(),new Class<?>[]{HttpSession.class},this);
        @Override public Object invoke(Object p,Method m,Object[] a){return switch(m.getName()){case "getAttribute"->values.get(a[0]);case "setAttribute"->{values.put((String)a[0],a[1]);yield null;}case "getId"->"test-session";default->defaultValue(m.getReturnType());};}
    }
    private static final class Req implements InvocationHandler {
        final HttpServletRequest proxy=(HttpServletRequest)Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),new Class<?>[]{HttpServletRequest.class},this);
        final String method,path,pathInfo,body;final Session session;
        Req(String m,String p,String pi,String b,Session s){method=m;path=p;pathInfo=pi;body=b==null?"":b;session=s;}
        @Override public Object invoke(Object p,Method m,Object[] a){return switch(m.getName()){case "getMethod"->method;case "getServletPath"->path;case "getPathInfo"->pathInfo;case "getContentType"->body.isEmpty()?null:"application/json";case "getReader"->new BufferedReader(new StringReader(body));case "getSession"->session==null?null:session.proxy;case "getParameter"->null;case "toString"->method+" "+path;default->defaultValue(m.getReturnType());};}
    }
    private static final class Resp implements InvocationHandler {
        final StringWriter out=new StringWriter();final PrintWriter writer=new PrintWriter(out);final HttpServletResponse proxy=(HttpServletResponse)Proxy.newProxyInstance(HttpServletResponse.class.getClassLoader(),new Class<?>[]{HttpServletResponse.class},this);int status;
        String body(){writer.flush();return out.toString();}
        @Override public Object invoke(Object p,Method m,Object[] a){return switch(m.getName()){case "setStatus"->{status=(int)a[0];yield null;}case "getStatus"->status;case "getWriter"->writer;case "isCommitted"->false;default->defaultValue(m.getReturnType());};}
    }
    /** Executes a real thread-local interleaving without touching desktop identity. */
    private static final class SecurityTestsContext {
        static boolean checkConcurrent() throws Exception {
            var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
            var gate=new java.util.concurrent.CountDownLatch(2);var release=new java.util.concurrent.CountDownLatch(1);
            try {
                var a=pool.submit(()->AuthorizationContext.withPrincipal(11,Role.LIBRARIAN,()->{gate.countDown();release.await();return AuthorizationContext.authenticatedUserId();}));
                var b=pool.submit(()->AuthorizationContext.withPrincipal(22,Role.MEMBER,()->{gate.countDown();release.await();return AuthorizationContext.authenticatedUserId();}));
                boolean ready=gate.await(3,java.util.concurrent.TimeUnit.SECONDS);release.countDown();
                return ready&&a.get()==11&&b.get()==22;
            } finally {release.countDown();pool.shutdownNow();}
        }
    }
}