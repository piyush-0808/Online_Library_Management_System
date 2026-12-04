package library.management.backend.dto;

import library.management.system.model.User;

/** Explicit account view that contains no password material. */
public record SafeUser(long userId, String username, String role, String status,
        String fullName, String email, String phone) {
    public static SafeUser from(User user) {
        return new SafeUser(user.getUserId(), user.getUsername(),
                user.getRole().name(), user.getStatus().name(), user.getFullName(),
                user.getEmail(), user.getPhone());
    }
}
