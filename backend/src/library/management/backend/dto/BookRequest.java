package library.management.backend.dto;

/** Client-editable book fields; actor identity and database ID are path/session derived. */
public record BookRequest(String isbn, String title, String author, String category,
        Integer publicationYear, Integer totalCopies, String itemType,
        String publisher, String description) { }
