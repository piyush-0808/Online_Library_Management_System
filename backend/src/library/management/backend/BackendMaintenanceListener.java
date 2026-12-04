package library.management.backend;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import library.management.system.dao.UserDAO;
import library.management.system.exception.LibraryException;
import library.management.system.model.MemberStatus;
import library.management.system.model.Role;
import library.management.system.service.AuthorizationService;
import library.management.system.service.FineService;
import library.management.system.service.IssueService;

/** Runs overdue status/fine maintenance on the backend, away from Swing clients. */
public final class BackendMaintenanceListener implements ServletContextListener {
    private ScheduledExecutorService scheduler;

    @Override public void contextInitialized(ServletContextEvent event) {
        scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "library-backend-maintenance");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(this::refreshOverdueRecords, 0, 1, TimeUnit.MINUTES);
    }

    private void refreshOverdueRecords() {
        try {
            var account = new UserDAO().findByUsername("admin").orElse(null);
            if (account == null || account.getRole() != Role.LIBRARIAN
                    || account.getStatus() != MemberStatus.ACTIVE) return;
            AuthorizationService.withAuthenticatedPrincipal(account.getUserId(), Role.LIBRARIAN, () -> {
                new IssueService().refreshOverdueStatuses();
                new FineService().refreshOverdueFinesInParallel();
                return null;
            });
        } catch (LibraryException | RuntimeException exception) {
            // Do not log database details or configuration values in a server log.
            System.err.println("Backend overdue maintenance could not complete.");
        }
    }

    @Override public void contextDestroyed(ServletContextEvent event) {
        if (scheduler != null) scheduler.shutdownNow();
    }
}
