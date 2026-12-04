package library.management.system.service;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/** Focused transport regression checks using a local in-process HTTP stub. */
final class BackendHttpClientTests {
    private BackendHttpClientTests() { }

    static void verifySessionCookieAndCsrf() throws Exception {
        AtomicReference<String> cookieOnMe = new AtomicReference<>();
        AtomicReference<String> csrfOnLogout = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/Context/api/auth/login", exchange -> {
            exchange.getResponseHeaders().add("Set-Cookie", "JSESSIONID=test-session; Path=/Context; HttpOnly");
            respond(exchange, "{\"success\":true,\"message\":\"ok\",\"data\":{\"csrfToken\":\"csrf-test\",\"user\":{\"userId\":7,\"username\":\"member\",\"role\":\"MEMBER\",\"status\":\"ACTIVE\",\"fullName\":\"Test User\",\"email\":\"test@example.com\",\"phone\":\"1234567890\"}}}");
        });
        server.createContext("/Context/api/me", exchange -> {
            cookieOnMe.set(exchange.getRequestHeaders().getFirst("Cookie"));
            respond(exchange, "{\"success\":true,\"message\":\"ok\",\"data\":{\"csrfToken\":\"csrf-test\",\"user\":{},\"member\":null}}");
        });
        server.createContext("/Context/api/auth/logout", exchange -> {
            csrfOnLogout.set(exchange.getRequestHeaders().getFirst("X-CSRF-Token"));
            respond(exchange, "{\"success\":true,\"message\":\"ok\",\"data\":{}}");
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/Context";
            BackendHttpClient client = BackendHttpClient.create(base);
            if (!client.getBaseUrl().equals(base + "/api")) {
                throw new AssertionError("Backend base URL was not normalized to the API root.");
            }
            client.login("member", "pass".toCharArray());
            client.get("/api/me");
            if (cookieOnMe.get() == null || !cookieOnMe.get().contains("JSESSIONID=test-session"))
                throw new AssertionError("Login session cookie was not reused.");
            client.logout();
            if (!"csrf-test".equals(csrfOnLogout.get()))
                throw new AssertionError("CSRF token was not sent on mutation.");
            if (AuthenticatedSession.currentUser() != null)
                throw new AssertionError("Logout did not clear local authenticated state.");
        } finally {
            server.stop(0);
        }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body)
            throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (var out = exchange.getResponseBody()) { out.write(bytes); }
    }
}
