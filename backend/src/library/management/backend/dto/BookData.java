package library.management.backend.dto;

import library.management.system.item.LibraryItem;

/** Explicit public representation of a catalog item. */
public record BookData(int bookId, String isbn, String title, String author,
        String category, int publicationYear, int totalCopies, int availableCopies,
        String publisher, String description, String itemType) {
    public static BookData from(LibraryItem item) {
        return new BookData(item.getItemId(), item.getIsbn(), item.getTitle(),
                item.getAuthor(), item.getCategory().name(), item.getPublicationYear(),
                item.getTotalCopies(), item.getAvailableCopies(), item.getPublisher(),
                item.getDescription(), item.getItemType());
    }
}
