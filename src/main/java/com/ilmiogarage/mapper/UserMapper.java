package com.ilmiogarage.mapper;

import com.ilmiogarage.dto.user.UserResponse;
import com.ilmiogarage.model.entity.User;
import org.springframework.stereotype.Component;

@Component
public class UserMapper {

    public UserResponse toResponse(User user) {
        if (user == null) {
            return null;
        }
        boolean hasPassword = user.getPasswordHash() != null && !user.getPasswordHash().isBlank();
        boolean hasGoogleAccount = user.getGoogleSub() != null && !user.getGoogleSub().isBlank();
        return new UserResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getCreatedAt(),
                hasPassword,
                hasGoogleAccount
        );
    }
}
