package library.management.backend.service;

import java.util.List;
import java.util.Optional;
import library.management.system.exception.LibraryException;
import library.management.system.item.LibraryItem;
import library.management.system.service.BookService;

/** Production adapter that delegates book rules and persistence to BookService. */
public final class ServiceBookOperations implements BookOperations {
    private final BookService books = new BookService();

    @Override public List<LibraryItem> search(String keyword) throws LibraryException {
        return books.searchBooks(keyword);
    }

    @Override public Optional<LibraryItem> findById(int bookId) throws LibraryException {
        return books.findBookById(bookId);
    }

    @Override public LibraryItem addBook(String isbn, String title, String author,
            String category, int publicationYear, int copies, String publisher,
            String description) throws LibraryException {
        return books.addBook(isbn, title, author, category, publicationYear,
                copies, copies, publisher, description);
    }

    @Override public LibraryItem addReferenceBook(String isbn, String title, String author,
            String category, int publicationYear, int copies, String publisher,
            String description) throws LibraryException {
        return books.addReferenceBook(isbn, title, author, category, publicationYear,
                copies, publisher, description);
    }

    @Override public boolean update(LibraryItem book) throws LibraryException {
        return books.updateBook(book);
    }

    @Override public boolean delete(int bookId) throws LibraryException {
        return books.deleteBook(bookId);
    }
}
