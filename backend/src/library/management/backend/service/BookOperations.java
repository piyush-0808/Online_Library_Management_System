package library.management.backend.service;

import java.util.List;
import java.util.Optional;
import library.management.system.exception.LibraryException;
import library.management.system.item.LibraryItem;

/** Narrow facade over existing BookService operations, injectable for tests. */
public interface BookOperations {
    List<LibraryItem> search(String keyword) throws LibraryException;
    Optional<LibraryItem> findById(int bookId) throws LibraryException;
    LibraryItem addBook(String isbn, String title, String author, String category,
            int publicationYear, int copies, String publisher, String description)
            throws LibraryException;
    LibraryItem addReferenceBook(String isbn, String title, String author, String category,
            int publicationYear, int copies, String publisher, String description)
            throws LibraryException;
    boolean update(LibraryItem book) throws LibraryException;
    boolean delete(int bookId) throws LibraryException;
}
