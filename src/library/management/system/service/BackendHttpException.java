package library.management.system.service;

import library.management.system.exception.DatabaseException;

/** Safe backend transport/API failure with its HTTP status. */
public final class BackendHttpException extends DatabaseException {
    private static final long serialVersionUID = 1L;
    private final int statusCode;
    public BackendHttpException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }
    public BackendHttpException(int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }
    public int getStatusCode() { return statusCode; }
}
