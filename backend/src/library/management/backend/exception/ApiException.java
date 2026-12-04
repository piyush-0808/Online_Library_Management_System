package library.management.backend.exception;

/** Safe client-facing API error with an HTTP status code. */
public final class ApiException extends RuntimeException {
    private final int statusCode;

    public ApiException(int statusCode, String safeMessage) {
        super(safeMessage);
        if (statusCode < 400 || statusCode > 599) {
            throw new IllegalArgumentException("API error status must be 4xx or 5xx.");
        }
        this.statusCode = statusCode;
    }

    public int statusCode() {
        return statusCode;
    }

    public static ApiException badRequest(String message) {
        return new ApiException(400, message);
    }

    public static ApiException methodNotAllowed() {
        return new ApiException(405, "HTTP method is not supported for this endpoint.");
    }
}
