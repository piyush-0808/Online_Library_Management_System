package library.management.backend.dto;

public record LoginData(SafeUser user, String csrfToken) { }
