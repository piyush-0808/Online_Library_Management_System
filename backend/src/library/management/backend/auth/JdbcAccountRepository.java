package library.management.backend.auth;

import java.util.Optional;
import library.management.system.dao.MemberDAO;
import library.management.system.dao.UserDAO;
import library.management.system.exception.DatabaseException;
import library.management.system.member.Member;
import library.management.system.model.User;

final class JdbcAccountRepository implements AccountRepository {
    @Override
    public Optional<User> findUserById(long userId) throws DatabaseException {
        return new UserDAO().findById(userId);
    }

    @Override
    public Optional<Member> findMemberByUserId(long userId) throws DatabaseException {
        return new MemberDAO().findByUserId(userId);
    }
}
