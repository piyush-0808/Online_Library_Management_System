package library.management.system.service;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/** Verifies the built desktop JAR resolves Gson from its manifest class path. */
public final class PackagedRuntimeProbe {
    private PackagedRuntimeProbe() { }

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/LibraryManagementBackend/api/auth/login", exchange -> {
            byte[] body = "{\"success\":false,\"message\":\"Authentication is temporarily unavailable.\",\"data\":null}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
            exchange.sendResponseHeaders(503, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        try {
            try {
                BackendHttpClient.create("http://127.0.0.1:" + server.getAddress().getPort()
                        + "/LibraryManagementBackend")
                        .login("unavailable-test", "not-a-real-password".toCharArray());
                throw new AssertionError("The unavailable backend unexpectedly accepted login.");
            } catch (BackendHttpException expected) {
                if (expected.getStatusCode() != 503
                        || !"Database connection failed. Check the backend database configuration."
                                .equals(expected.getMessage())) {
                    throw new AssertionError("Backend outage was not handled safely.", expected);
                }
            }
            System.out.println("PASS: packaged Gson loaded; unavailable backend returned safe 503.");
        } finally {
            server.stop(0);
        }
        // HttpClient may retain selector threads after a short-lived probe process.
        System.exit(0);
    }
}
