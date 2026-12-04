package library.management.backend.auth;

import java.util.Optional;
import library.management.system.exception.DatabaseException;
import library.management.system.member.Member;
import library.management.system.model.User;

/** Read-only account lookup seam used by request authorization and unit tests. */
public interface AccountRepository {
    Optional<User> findUserById(long userId) throws DatabaseException;
    Optional<Member> findMemberByUserId(long userId) throws DatabaseException;
}
