package library.management.backend.util;

import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;
import library.management.backend.exception.ApiException;

/** Reusable checks for request values before they reach application services. */
public final class RequestValidator {
    private static final Pattern EMAIL = Pattern.compile(
            "^[A-Z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Z0-9](?:[A-Z0-9-]{0,61}[A-Z0-9])?"
                    + "(?:\\.[A-Z0-9](?:[A-Z0-9-]{0,61}[A-Z0-9])?)+$",
            Pattern.CASE_INSENSITIVE);

    private RequestValidator() { }

    public static String requiredString(String name, String value) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest(name + " is required.");
        }
        return value.trim();
    }

    public static long positiveId(String name, String value) {
        String normalized = requiredString(name, value);
        try {
            long id = Long.parseLong(normalized);
            if (id <= 0) throw new NumberFormatException();
            return id;
        } catch (NumberFormatException exception) {
            throw ApiException.badRequest(name + " must be a positive numeric ID.");
        }
    }

    public static String validEmail(String value) {
        String email = requiredString("Email", value);
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw ApiException.badRequest("Email format is invalid.");
        }
        return email;
    }

    public static char[] requiredPassword(char[] password) {
        if (password == null || password.length == 0) {
            throw ApiException.badRequest("Password is required.");
        }
        return password;
    }

    public static void requireJsonContentType(HttpServletRequest request) {
        String contentType = request.getContentType();
        if (contentType == null
                || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
            throw ApiException.badRequest("Content-Type must be application/json.");
        }
    }
}
