package library.management.backend.auth;

import library.management.system.exception.AuthenticationException;
import library.management.system.exception.DatabaseException;
import library.management.system.model.User;

@FunctionalInterface
public interface CredentialVerifier {
    User verify(String username, char[] password)
            throws AuthenticationException, DatabaseException;
}
