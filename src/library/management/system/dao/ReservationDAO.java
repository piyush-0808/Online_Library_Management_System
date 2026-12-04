package library.management.system.dao;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import library.management.system.db.DBConnection;
import library.management.system.db.DatabaseTransaction;
import library.management.system.exception.DatabaseException;
import library.management.system.exception.InvalidInputException;
import library.management.system.exception.LibraryException;
import library.management.system.exception.MemberBlockedException;
import library.management.system.member.Member;
import library.management.system.member.MemberFactory;
import library.management.system.model.MemberStatus;
import library.management.system.model.MemberType;
import library.management.system.model.Reservation;

public class ReservationDAO
        implements GenericDAO<Reservation, Long> {

    private final DBConnection dbConnection;

    public ReservationDAO() {
        this.dbConnection = DBConnection.getInstance();
    }

    /** Serialize reservation requests for a member and book before insert. */
    public Reservation createWaitingAtomically(Reservation reservation)
            throws LibraryException {
        try (Connection connection = dbConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement statement = connection.prepareStatement("""
                        SELECT u.status FROM members m
                        JOIN users u ON u.user_id = m.user_id
                        WHERE m.member_id = ? FOR UPDATE
                        """)) {
                    statement.setString(1, reservation.getMemberId());
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            throw new InvalidInputException("Member not found.");
                        }
                        if (!"ACTIVE".equalsIgnoreCase(result.getString("status"))) {
                            throw new MemberBlockedException(
                                    "Only active members can reserve books.");
                        }
                    }
                }

                int availableCopies;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT available_copies FROM books WHERE book_id = ? FOR UPDATE")) {
                    statement.setLong(1, reservation.getBookId());
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            throw new InvalidInputException("Book not found.");
                        }
                        availableCopies = result.getInt("available_copies");
                    }
                }
                if (availableCopies > 0) {
                    throw new InvalidInputException(
                            "A copy is available; a reservation is not needed.");
                }

                try (PreparedStatement statement = connection.prepareStatement("""
                        SELECT 1 FROM issues
                        WHERE member_id = ? AND book_id = ?
                          AND status IN ('ISSUED', 'OVERDUE')
                        LIMIT 1 FOR UPDATE
                        """)) {
                    statement.setString(1, reservation.getMemberId());
                    statement.setLong(2, reservation.getBookId());
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            throw new InvalidInputException(
                                    "You already have this book issued.");
                        }
                    }
                }

                try (PreparedStatement statement = connection.prepareStatement("""
                        SELECT 1 FROM reservations
                        WHERE member_id = ? AND book_id = ? AND status IN ('WAITING', 'READY')
                        LIMIT 1 FOR UPDATE
                        """)) {
                    statement.setString(1, reservation.getMemberId());
                    statement.setLong(2, reservation.getBookId());
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            throw new InvalidInputException(
                                    "You already have a waiting reservation for this book.");
                        }
                    }
                }

                try (PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO reservations (member_id, book_id, status)
                        VALUES (?, ?, 'WAITING')
                        """, Statement.RETURN_GENERATED_KEYS)) {
                    statement.setString(1, reservation.getMemberId());
                    statement.setLong(2, reservation.getBookId());
                    statement.executeUpdate();
                    try (ResultSet keys = statement.getGeneratedKeys()) {
                        if (!keys.next()) {
                            throw new SQLException(
                                    "Could not retrieve reservation ID.");
                        }
                        reservation.setReservationId(keys.getLong(1));
                    }
                }
                connection.commit();
                return reservation;
            } catch (LibraryException | SQLException ex) {
                connection.rollback();
                throw ex;
            }
        } catch (LibraryException ex) {
            throw ex;
        } catch (SQLException ex) {
            throw new DatabaseException("Could not create reservation.", ex);
        }
    }

    public Optional<Reservation> fulfillNextAtomically(long bookId)
            throws DatabaseException {
        try (Connection connection = dbConnection.getConnection()) {
            return DatabaseTransaction.execute(connection, transaction -> {
                try (PreparedStatement statement = transaction.prepareStatement(
                        "SELECT book_id FROM books WHERE book_id = ? FOR UPDATE")) {
                    statement.setLong(1, bookId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            throw new SQLException("Book not found.");
                        }
                    }
                }
                return Optional.ofNullable(
                        promoteNextEligibleWaitingReservation(transaction, bookId));
            });
        } catch (SQLException ex) {
            throw new DatabaseException("Could not fulfill reservation.", ex);
        }
    }

    /** Reconciles stale READY holds and promotes older eligible waiters. */
    public void refreshBookReservationState(long bookId)
            throws DatabaseException {
        try (Connection connection = dbConnection.getConnection()) {
            DatabaseTransaction.execute(connection, transaction -> {
                try (PreparedStatement statement = transaction.prepareStatement(
                        "SELECT book_id FROM books WHERE book_id = ? FOR UPDATE")) {
                    statement.setLong(1, bookId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            throw new SQLException("Book not found.");
                        }
                    }
                }
                promoteNextEligibleWaitingReservation(transaction, bookId);
                return null;
            });
        } catch (SQLException ex) {
            throw new DatabaseException(
                    "Could not refresh book reservation state.", ex);
        }
    }

    /**
     * Holds one available copy for the oldest currently eligible waiter.
     * Caller must already hold the book row lock inside its transaction.
     */
    Reservation promoteNextEligibleWaitingReservation(Connection connection, long bookId)
            throws SQLException {
        releaseIneligibleReadyReservations(connection, bookId);
        int availableCopies;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT available_copies FROM books WHERE book_id = ?")) {
            statement.setLong(1, bookId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new SQLException("Book not found.");
                }
                availableCopies = result.getInt("available_copies");
            }
        }
        if (availableCopies <= 0) {
            return null;
        }

        List<Reservation> waiting = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT reservation_id, member_id, book_id, reservation_date, status
                FROM reservations
                WHERE book_id = ? AND status = 'WAITING'
                ORDER BY reservation_date, reservation_id
                FOR UPDATE
                """)) {
            statement.setLong(1, bookId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    waiting.add(mapResultSet(rows));
                }
            }
        }

        for (Reservation candidate : waiting) {
            if (!isEligibleForReady(connection, candidate)) {
                continue;
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE reservations SET status = 'READY'
                    WHERE reservation_id = ? AND status = 'WAITING'
                    """)) {
                statement.setLong(1, candidate.getReservationId());
                if (statement.executeUpdate() != 1) {
                    continue;
                }
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE books SET available_copies = available_copies - 1
                    WHERE book_id = ? AND available_copies > 0
                    """)) {
                statement.setLong(1, bookId);
                if (statement.executeUpdate() != 1) {
                    throw new SQLException("Could not hold an available copy.");
                }
            }
            candidate.setStatus("READY");
            return candidate;
        }
        return null;
    }

    /** Releases copies held by members who are no longer eligible to borrow. */
    private void releaseIneligibleReadyReservations(
            Connection connection, long bookId) throws SQLException {
        List<Reservation> ready = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT reservation_id, member_id, book_id, reservation_date, status
                FROM reservations
                WHERE book_id = ? AND status = 'READY'
                ORDER BY reservation_date, reservation_id
                FOR UPDATE
                """)) {
            statement.setLong(1, bookId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    ready.add(mapResultSet(rows));
                }
            }
        }
        for (Reservation reservation : ready) {
            if (isEligibleForReady(connection, reservation)) {
                continue;
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE reservations SET status = 'WAITING'
                    WHERE reservation_id = ? AND status = 'READY'
                    """)) {
                statement.setLong(1, reservation.getReservationId());
                if (statement.executeUpdate() == 1) {
                    try (PreparedStatement inventory = connection.prepareStatement("""
                            UPDATE books
                            SET available_copies = LEAST(total_copies, available_copies + 1)
                            WHERE book_id = ?
                            """)) {
                        inventory.setLong(1, bookId);
                        if (inventory.executeUpdate() != 1) {
                            throw new SQLException(
                                    "Could not release an ineligible reservation hold.");
                        }
                    }
                }
            }
        }
    }

    private boolean isEligibleForReady(Connection connection, Reservation reservation)
            throws SQLException {
        String sql = """
                SELECT m.member_type, u.status,
                       (SELECT COUNT(*) FROM issues i
                        WHERE i.member_id = m.member_id
                          AND i.status IN ('ISSUED', 'OVERDUE')) active_count,
                       (SELECT COUNT(*) FROM issues i
                        WHERE i.member_id = m.member_id AND i.book_id = ?
                          AND i.status IN ('ISSUED', 'OVERDUE')) same_book_count,
                       (SELECT COALESCE(SUM(GREATEST(f.amount - f.paid_amount, 0)), 0)
                        FROM fines f WHERE f.member_id = m.member_id
                          AND f.status = 'UNPAID') unpaid_balance
                FROM members m JOIN users u ON u.user_id = m.user_id
                WHERE m.member_id = ?
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, reservation.getBookId());
            statement.setString(2, reservation.getMemberId());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()
                        || !"ACTIVE".equalsIgnoreCase(result.getString("status"))) {
                    return false;
                }
                MemberType type = MemberType.valueOf(
                        result.getString("member_type").toUpperCase());
                MemberStatus status = MemberStatus.valueOf(
                        result.getString("status").toUpperCase());
                Member member = MemberFactory.createMember(
                        type, reservation.getMemberId(), status, "", "", "");
                try {
                    member.ensureCanBorrow();
                } catch (LibraryException ex) {
                    return false;
                }
                return result.getInt("active_count") < member.getMaxBooks()
                        && result.getInt("same_book_count") == 0
                        && result.getDouble("unpaid_balance") <= 100.0;
            }
        }
    }

    @Override
    public Optional<Reservation> findById(Long reservationId)
            throws DatabaseException {

        String sql = """
                SELECT reservation_id,
                       member_id,
                       book_id,
                       reservation_date,
                       status
                FROM reservations
                WHERE reservation_id = ?
                """;

        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(sql)) {

            statement.setLong(1, reservationId);

            try (ResultSet resultSet =
                         statement.executeQuery()) {

                if (resultSet.next()) {
                    return Optional.of(
                            mapResultSet(resultSet)
                    );
                }

                return Optional.empty();
            }

        } catch (SQLException e) {
            throw new DatabaseException(
                    "Could not find reservation.",
                    e
            );
        }
    }

    @Override
    public List<Reservation> findAll()
            throws DatabaseException {

        String sql = """
                SELECT reservation_id,
                       member_id,
                       book_id,
                       reservation_date,
                       status
                FROM reservations
                ORDER BY reservation_date ASC,
                         reservation_id ASC
                """;

        List<Reservation> reservations =
                new ArrayList<>();

        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(sql);
             ResultSet resultSet =
                     statement.executeQuery()) {

            while (resultSet.next()) {
                reservations.add(
                        mapResultSet(resultSet)
                );
            }

            return reservations;

        } catch (SQLException e) {
            throw new DatabaseException(
                    "Could not retrieve reservations.",
                    e
            );
        }
    }

    @Override
    public Reservation save(
            Reservation reservation)
            throws DatabaseException {

        String sql = """
                INSERT INTO reservations
                (member_id, book_id, reservation_date, status)
                VALUES (?, ?, ?, ?)
                """;

        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(
                             sql,
                             Statement.RETURN_GENERATED_KEYS)) {

            statement.setString(
                    1,
                    reservation.getMemberId()
            );

            statement.setLong(
                    2,
                    reservation.getBookId()
            );

            LocalDateValue date =
                    new LocalDateValue(
                            reservation.getReservationDate()
                    );

            statement.setDate(
                    3,
                    date.toSqlDate()
            );

            statement.setString(
                    4,
                    reservation.getStatus()
            );

            statement.executeUpdate();

            try (ResultSet keys =
                         statement.getGeneratedKeys()) {

                if (keys.next()) {
                    reservation.setReservationId(
                            keys.getLong(1)
                    );
                }
            }

            return reservation;

        } catch (SQLException e) {
            throw new DatabaseException(
                    "Could not save reservation.",
                    e
            );
        }
    }

    @Override
    public boolean update(
            Reservation reservation)
            throws DatabaseException {

        String sql = """
                UPDATE reservations
                SET status = ?
                WHERE reservation_id = ?
                """;

        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(sql)) {

            statement.setString(
                    1,
                    reservation.getStatus()
            );

            statement.setLong(
                    2,
                    reservation.getReservationId()
            );

            return statement.executeUpdate() > 0;

        } catch (SQLException e) {
            throw new DatabaseException(
                    "Could not update reservation.",
                    e
            );
        }
    }

    @Override
    public boolean delete(Long reservationId)
            throws DatabaseException {

        String sql = """
                DELETE FROM reservations
                WHERE reservation_id = ?
                """;

        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(sql)) {

            statement.setLong(1, reservationId);

            return statement.executeUpdate() > 0;

        } catch (SQLException e) {
            throw new DatabaseException(
                    "Could not delete reservation.",
                    e
            );
        }
    }

    /**
     * Returns reservations of a particular member.
     */
    public List<Reservation> findByMemberId(
            String memberId)
            throws DatabaseException {

        String sql = """
                SELECT reservation_id,
                       member_id,
                       book_id,
                       reservation_date,
                       status
                FROM reservations
                WHERE member_id = ?
                ORDER BY reservation_date ASC,
                         reservation_id ASC
                """;

        return findByMember(
                sql,
                memberId
        );
    }

    /**
     * Returns all reservations for a particular book
     * in queue order.
     */
    public List<Reservation> findByBookId(
            long bookId)
            throws DatabaseException {

        String sql = """
                SELECT reservation_id,
                       member_id,
                       book_id,
                       reservation_date,
                       status
                FROM reservations
                WHERE book_id = ?
                  AND status = 'WAITING'
                ORDER BY reservation_date ASC,
                         reservation_id ASC
                """;

        List<Reservation> reservations =
                new ArrayList<>();

        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(sql)) {

            statement.setLong(1, bookId);

            try (ResultSet resultSet =
                         statement.executeQuery()) {

                while (resultSet.next()) {
                    reservations.add(
                            mapResultSet(resultSet)
                    );
                }
            }

            return reservations;

        } catch (SQLException e) {
            throw new DatabaseException(
                    "Could not retrieve book reservations.",
                    e
            );
        }
    }

    /**
     * Returns only waiting reservations of a book.
     */
    public List<Reservation> findWaitingByBookId(
            long bookId)
            throws DatabaseException {

        return findByBookId(bookId);
    }

    /**
     * Finds the first waiting reservation in queue.
     */
    public Optional<Reservation> findFirstWaiting(
            long bookId)
            throws DatabaseException {

        String sql = """
                SELECT reservation_id,
                       member_id,
                       book_id,
                       reservation_date,
                       status
                FROM reservations
                WHERE book_id = ?
                  AND status = 'WAITING'
                ORDER BY reservation_date ASC,
                         reservation_id ASC
                LIMIT 1
                """;

        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(sql)) {

            statement.setLong(1, bookId);

            try (ResultSet resultSet =
                         statement.executeQuery()) {

                if (resultSet.next()) {
                    return Optional.of(
                            mapResultSet(resultSet)
                    );
                }

                return Optional.empty();
            }

        } catch (SQLException e) {
            throw new DatabaseException(
                    "Could not find reservation queue.",
                    e
            );
        }
    }

    /**
     * Checks whether a member already has a waiting
     * reservation for the same book.
     */
    public boolean hasWaitingReservation(
            String memberId,
            long bookId)
            throws DatabaseException {

        String sql = """
                SELECT 1
                FROM reservations
                WHERE member_id = ?
                  AND book_id = ?
                  AND status IN ('WAITING', 'READY')
                LIMIT 1
                """;

        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(sql)) {

            statement.setString(1, memberId);
            statement.setLong(2, bookId);

            try (ResultSet resultSet =
                         statement.executeQuery()) {

                return resultSet.next();
            }

        } catch (SQLException e) {
            throw new DatabaseException(
                    "Could not check existing reservation.",
                    e
            );
        }
    }

    public boolean hasReadyReservation(String memberId, long bookId)
            throws DatabaseException {
        String sql = """
                SELECT 1 FROM reservations
                WHERE member_id = ? AND book_id = ? AND status = 'READY'
                LIMIT 1
                """;
        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, memberId);
            statement.setLong(2, bookId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Could not check held reservation.", ex);
        }
    }

    /**
     * Updates reservation status.
     */
    public boolean updateStatus(
            long reservationId,
            String status)
            throws DatabaseException {

        String sql = """
                UPDATE reservations
                SET status = ?
                WHERE reservation_id = ?
                """;

        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(sql)) {

            statement.setString(1, status);
            statement.setLong(2, reservationId);

            return statement.executeUpdate() > 0;

        } catch (SQLException e) {
            throw new DatabaseException(
                    "Could not update reservation status.",
                    e
            );
        }
    }

    /**
     * Cancels a reservation.
     */
    public boolean cancel(
            long reservationId)
            throws DatabaseException {
        return cancelAtomically(reservationId, null);
    }

    public boolean cancel(long reservationId, String expectedMemberId)
            throws DatabaseException {
        return cancelAtomically(reservationId, expectedMemberId);
    }

    private boolean cancelAtomically(long reservationId, String expectedMemberId)
            throws DatabaseException {
        try (Connection connection = dbConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                long bookId;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT book_id FROM reservations WHERE reservation_id = ?")) {
                    statement.setLong(1, reservationId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            connection.commit();
                            return false;
                        }
                        bookId = result.getLong("book_id");
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT book_id FROM books WHERE book_id = ? FOR UPDATE")) {
                    statement.setLong(1, bookId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            throw new SQLException("Book not found.");
                        }
                    }
                }
                String status;
                String memberId;
                try (PreparedStatement statement = connection.prepareStatement("""
                        SELECT status, member_id FROM reservations
                        WHERE reservation_id = ? FOR UPDATE
                        """)) {
                    statement.setLong(1, reservationId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            connection.commit();
                            return false;
                        }
                        status = result.getString("status");
                        memberId = result.getString("member_id");
                    }
                }
                if (expectedMemberId != null && !expectedMemberId.equals(memberId)) {
                    connection.rollback();
                    return false;
                }
                if (!"WAITING".equals(status) && !"READY".equals(status)) {
                    connection.commit();
                    return false;
                }
                try (PreparedStatement statement = connection.prepareStatement("""
                        UPDATE reservations SET status = 'CANCELLED'
                        WHERE reservation_id = ? AND status IN ('WAITING', 'READY')
                        """)) {
                    statement.setLong(1, reservationId);
                    if (statement.executeUpdate() != 1) {
                        connection.rollback();
                        return false;
                    }
                }
                if ("READY".equals(status)) {
                    if (!holdNextWaitingReservation(connection, bookId)) {
                        try (PreparedStatement statement = connection.prepareStatement("""
                                UPDATE books SET available_copies = LEAST(total_copies, available_copies + 1)
                                WHERE book_id = ?
                                """)) {
                            statement.setLong(1, bookId);
                            statement.executeUpdate();
                        }
                    }
                }
                connection.commit();
                return true;
            } catch (SQLException ex) {
                connection.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Could not cancel reservation.", ex);
        }
    }

    /** Reassigns a held copy to the next waiter without changing inventory. */
    private boolean holdNextWaitingReservation(Connection connection, long bookId)
            throws SQLException {
        releaseIneligibleReadyReservations(connection, bookId);
        List<Reservation> waiting = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT reservation_id, member_id, book_id, reservation_date, status
                FROM reservations
                WHERE book_id = ? AND status = 'WAITING'
                ORDER BY reservation_date, reservation_id
                FOR UPDATE
                """)) {
            statement.setLong(1, bookId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    waiting.add(mapResultSet(rows));
                }
            }
        }
        for (Reservation candidate : waiting) {
            if (!isEligibleForReady(connection, candidate)) {
                continue;
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE reservations SET status = 'READY'
                    WHERE reservation_id = ? AND status = 'WAITING'
                    """)) {
                statement.setLong(1, candidate.getReservationId());
                if (statement.executeUpdate() == 1) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Marks a reservation as fulfilled.
     */
    public boolean fulfill(
            long reservationId)
            throws DatabaseException {

        return updateStatus(
                reservationId,
                "FULFILLED"
        );
    }

    private List<Reservation> findByMember(
            String sql,
            String memberId)
            throws DatabaseException {

        List<Reservation> reservations =
                new ArrayList<>();

        try (Connection connection = dbConnection.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(sql)) {

            statement.setString(1, memberId);

            try (ResultSet resultSet =
                         statement.executeQuery()) {

                while (resultSet.next()) {
                    reservations.add(
                            mapResultSet(resultSet)
                    );
                }
            }

            return reservations;

        } catch (SQLException e) {
            throw new DatabaseException(
                    "Could not retrieve member reservations.",
                    e
            );
        }
    }

    private Reservation mapResultSet(
            ResultSet resultSet)
            throws SQLException {

        Date reservationDate =
                resultSet.getDate(
                        "reservation_date"
                );

        return new Reservation(
                resultSet.getLong("reservation_id"),
                resultSet.getString("member_id"),
                resultSet.getLong("book_id"),
                reservationDate != null
                        ? reservationDate.toLocalDate()
                        : null,
                resultSet.getString("status")
        );
    }

    /**
     * Small helper to keep date handling explicit.
     */
    private static final class LocalDateValue {

        private final java.time.LocalDate value;

        private LocalDateValue(
                java.time.LocalDate value) {

            this.value = value;
        }

        private Date toSqlDate() {

            if (value == null) {
                return new Date(
                        System.currentTimeMillis()
                );
            }

            return Date.valueOf(value);
        }
    }
}
