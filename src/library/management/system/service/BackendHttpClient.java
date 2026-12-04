package library.management.system.service;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import library.management.system.exception.AuthenticationException;
import library.management.system.exception.DatabaseException;
import library.management.system.model.MemberStatus;
import library.management.system.model.Role;
import library.management.system.model.User;

/** Shared Java 17 HTTP client for the desktop-to-Servlet boundary. */
public final class BackendHttpClient {
    private static final Gson GSON = new Gson();
    private static final AtomicReference<BackendHttpClient> DEFAULT = new AtomicReference<>();
    private final URI baseUri;
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient http;
    private volatile String csrfToken;

    private BackendHttpClient(String configuredUrl) {
        String normalized = configuredUrl == null || configuredUrl.isBlank()
                ? "https://localhost:8443/LibraryManagementBackend/api" : configuredUrl.trim();
        while (normalized.endsWith("/")) normalized = normalized.substring(0, normalized.length() - 1);
        try {
            URI configuredUri = URI.create(normalized);
            if (configuredUri.getUserInfo() != null) throw new IllegalArgumentException();
            if (configuredUri.getRawQuery() != null || configuredUri.getRawFragment() != null) {
                throw new IllegalArgumentException();
            }
            if (!"http".equalsIgnoreCase(configuredUri.getScheme())
                    && !"https".equalsIgnoreCase(configuredUri.getScheme())) {
                throw new IllegalArgumentException();
            }
            String path = configuredUri.getRawPath() == null ? "" : configuredUri.getRawPath();
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            if (!path.endsWith("/api")) path += "/api";
            baseUri = URI.create(configuredUri.getScheme() + "://"
                    + configuredUri.getRawAuthority() + path + "/");
        }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("Backend URL is invalid.", e); }
        HttpClient.Builder builder = HttpClient.newBuilder().cookieHandler(cookies)
                .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER);
        SSLContext developmentContext = developmentSslContext(baseUri);
        if (developmentContext != null) builder.sslContext(developmentContext);
        http = builder.build();
    }

    public static BackendHttpClient getDefault() {
        BackendHttpClient client = DEFAULT.get();
        if (client != null) return client;
        String url = System.getProperty("library.backend.url");
        if (url == null || url.isBlank()) url = System.getenv("LIBRARY_BACKEND_URL");
        BackendHttpClient created = new BackendHttpClient(url);
        DEFAULT.compareAndSet(null, created);
        return DEFAULT.get();
    }

    /** Public factory keeps clients/cookies isolated in tests or separate desktop sessions. */
    public static BackendHttpClient create(String baseUrl) { return new BackendHttpClient(baseUrl); }

    public User login(String username, char[] password)
            throws AuthenticationException, DatabaseException {
        if (password == null || password.length == 0) throw new AuthenticationException("Password is required.");
        try {
            JsonElement data = request("POST", "/api/auth/login",
                    Map.of("username", username, "password", new String(password)), true);
            CurrentResponse result = GSON.fromJson(data, CurrentResponse.class);
            csrfToken = result.csrfToken();
            User user = result.user().toUser();
            AuthenticatedSession.establish(user);
            return user;
        } catch (BackendHttpException e) {
            clearIfUnauthorized(e);
            if (e.getStatusCode() == 401) throw new AuthenticationException(e.getMessage());
            throw e;
        }
    }

    public User currentUser() throws DatabaseException {
        JsonElement data = request("GET", "/api/me", null, false);
        CurrentResponse result = GSON.fromJson(data, CurrentResponse.class);
        csrfToken = result.csrfToken();
        return result.user().toUser();
    }

    public String currentMemberId() throws DatabaseException {
        JsonElement data = request("GET", "/api/me", null, false);
        updateCsrf(data);
        if (data == null || !data.isJsonObject() || !data.getAsJsonObject().has("member")
                || data.getAsJsonObject().get("member").isJsonNull()) return null;
        JsonElement memberId = data.getAsJsonObject().getAsJsonObject("member").get("memberId");
        return memberId == null || memberId.isJsonNull() ? null : memberId.getAsString();
    }

    public void logout() throws DatabaseException {
        try { request("POST", "/api/auth/logout", Map.of(), false); }
        finally { clearSession(); }
    }

    /** Clears local UI/session state even when the server is temporarily unreachable. */
    public void logoutBestEffort() {
        try { logout(); } catch (DatabaseException ignored) { clearSession(); }
    }

    public JsonElement get(String path) throws DatabaseException { return request("GET", path, null, false); }
    public JsonElement send(String method, String path, Object body) throws DatabaseException {
        return request(method, path, body, false);
    }
    public <T> T get(String path, Class<T> type) throws DatabaseException {
        return GSON.fromJson(get(path), type);
    }
    public <T> List<T> getList(String path, Class<T> type) throws DatabaseException {
        Type listType = TypeToken.getParameterized(List.class, type).getType();
        return GSON.fromJson(get(path), listType);
    }
    public <T> T send(String method, String path, Object body, Class<T> type) throws DatabaseException {
        JsonElement data = send(method, path, body);
        return data == null || data.isJsonNull() ? null : GSON.fromJson(data, type);
    }

    public User requireLocalUser(User user, Role requiredRole) {
        User principal = AuthenticatedSession.currentUser();
        if (user == null || principal == null || user.getUserId() != principal.getUserId()
                || (requiredRole != null && principal.getRole() != requiredRole))
            throw new SecurityException("The current backend session does not authorize this screen.");
        return principal;
    }

    public User requireLocalSessionUser(User presented) {
        User principal = AuthenticatedSession.currentUser();
        if (presented == null || principal == null || presented.getUserId() != principal.getUserId())
            throw new SecurityException("The backend session is not authenticated.");
        return principal;
    }

    public void clearSession() {
        csrfToken = null;
        cookies.getCookieStore().removeAll();
        AuthenticatedSession.clear();
    }

    /** API root used by this client, without a trailing slash. */
    public String getBaseUrl() {
        String value = baseUri.toString();
        return value.substring(0, value.length() - 1);
    }

    private JsonElement request(String method, String path, Object body, boolean login)
            throws DatabaseException {
        String relativePath = path.startsWith("/") ? path.substring(1) : path;
        if (relativePath.equals("api")) relativePath = "";
        else if (relativePath.startsWith("api/")) relativePath = relativePath.substring(4);
        HttpRequest.Builder builder = HttpRequest.newBuilder(baseUri.resolve(relativePath))
                .timeout(Duration.ofSeconds(20)).header("Accept", "application/json");
        if (body != null) builder.header("Content-Type", "application/json; charset=UTF-8");
        if (login || "/api/members".equals(path) && "POST".equals(method))
            builder.header("X-Requested-With", "XMLHttpRequest");
        if (isMutation(method) && csrfToken != null) builder.header("X-CSRF-Token", csrfToken);
        String json = body == null ? "" : GSON.toJson(body);
        builder.method(method, body == null && !isMutation(method)
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json));
        try {
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            JsonObject envelope = parseEnvelope(response.body());
            int status = response.statusCode();
            if (status < 200 || status >= 300 || envelope.has("success") && !envelope.get("success").getAsBoolean()) {
                String message = envelope.has("message") ? envelope.get("message").getAsString() : "Backend request failed.";
                BackendHttpException failure = new BackendHttpException(status, safeMessage(status, message));
                clearIfUnauthorized(failure);
                throw failure;
            }
            JsonElement data = envelope.get("data");
            updateCsrf(data);
            return data;
        } catch (IOException e) {
            String message = hasCause(e, javax.net.ssl.SSLException.class)
                    ? "The backend TLS certificate is not trusted or its hostname does not match."
                    : "Cannot connect to the library backend.";
            throw new BackendHttpException(503, message, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BackendHttpException(503, "The backend request was interrupted.", e);
        } catch (BackendHttpException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BackendHttpException(502, "The backend returned an invalid response.", e);
        }
    }

    private static JsonObject parseEnvelope(String text) throws BackendHttpException {
        try {
            JsonElement parsed = JsonParser.parseString(text == null || text.isBlank() ? "{}" : text);
            if (!parsed.isJsonObject()) throw new IllegalStateException();
            return parsed.getAsJsonObject();
        } catch (RuntimeException e) { throw new BackendHttpException(502, "The backend returned an invalid response.", e); }
    }
    private static String safeMessage(int status, String message) {
        if (status == 401) return "Invalid username or password.";
        if (status == 403) {
            return message != null && message.toLowerCase(java.util.Locale.ROOT).contains("csrf")
                    ? "CSRF validation failed."
                    : "Request origin could not be verified.";
        }
        if (status == 503) {
            if ("Authentication is temporarily unavailable.".equals(message)) {
                return "Database connection failed. Check the backend database configuration.";
            }
            return "Backend service is temporarily unavailable.";
        }
        if (status >= 500) return "Internal server error.";
        return message == null || message.isBlank() ? "Backend rejected the request." : message;
    }

    /** Trust only an explicitly configured development certificate; hostname checks stay enabled. */
    private static SSLContext developmentSslContext(URI endpoint) {
        Path certificatePath = configuredDevelopmentCertificate(endpoint);
        if (certificatePath == null) return null;
        try (InputStream input = Files.newInputStream(certificatePath)) {
            Certificate certificate = CertificateFactory.getInstance("X.509")
                    .generateCertificate(input);
            KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
            trustStore.load(null, null);
            trustStore.setCertificateEntry("library-backend-development", certificate);
            TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm());
            trustManagers.init(trustStore);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, trustManagers.getTrustManagers(), new SecureRandom());
            return context;
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "The configured backend development certificate could not be loaded.", exception);
        }
    }

    private static Path configuredDevelopmentCertificate(URI endpoint) {
        String configured = System.getProperty("library.backend.trustCertificate");
        if (configured == null || configured.isBlank()) {
            configured = System.getenv("LIBRARY_BACKEND_TRUST_CERT");
        }
        if (configured != null && !configured.isBlank()) return Path.of(configured.trim());

        String host = endpoint.getHost();
        if (host == null || !("localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host) || "::1".equals(host))) return null;

        Path candidate = Path.of(System.getProperty("user.dir"));
        for (int i = 0; i < 5 && candidate != null; i++, candidate = candidate.getParent()) {
            Path certificate = candidate.resolve(".local-runtime/tls/localhost-cert.pem");
            if (Files.isRegularFile(certificate)) return certificate;
        }
        try {
            Path codeLocation = Path.of(BackendHttpClient.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            candidate = Files.isDirectory(codeLocation) ? codeLocation : codeLocation.getParent();
            for (int i = 0; i < 5 && candidate != null; i++, candidate = candidate.getParent()) {
                Path certificate = candidate.resolve(".local-runtime/tls/localhost-cert.pem");
                if (Files.isRegularFile(certificate)) return certificate;
            }
        } catch (Exception ignored) {
            // Fall back to the JVM's normal trust store when code location is unavailable.
        }
        return null;
    }

    private static boolean hasCause(Throwable error, Class<? extends Throwable> type) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (type.isInstance(current)) return true;
        }
        return false;
    }
    private void updateCsrf(JsonElement data) {
        if (data != null && data.isJsonObject()) {
            JsonElement token = data.getAsJsonObject().get("csrfToken");
            if (token != null && !token.isJsonNull()) csrfToken = token.getAsString();
        }
    }
    private static boolean isMutation(String method) {
        return "POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method) || "DELETE".equals(method);
    }
    private void clearIfUnauthorized(BackendHttpException exception) {
        if (exception.getStatusCode() == 401) clearSession();
    }

    private record CurrentResponse(DesktopUser user, String csrfToken, String memberId, Object member) { }
    private record DesktopUser(long userId, String username, String role, String status,
            String fullName, String email, String phone) {
        User toUser() {
            return new User(userId, username, null, null, null, 0,
                    Role.valueOf(role), MemberStatus.valueOf(status), fullName, email, phone);
        }
    }
}
