package com.ilmiogarage.mapper;

import com.ilmiogarage.dto.user.UserResponse;
import com.ilmiogarage.model.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class UserMapperTest {

    private final UserMapper userMapper = new UserMapper();

    @Test
    @DisplayName("Account solo email/password -> hasPassword=true, hasGoogleAccount=false")
    void toResponse_emailPasswordOnly() {
        User user = new User(UUID.randomUUID(), "Mario", "mario@example.com", "$2a$10$hash", null);

        UserResponse response = userMapper.toResponse(user);

        assertThat(response.hasPassword()).isTrue();
        assertThat(response.hasGoogleAccount()).isFalse();
    }

    @Test
    @DisplayName("Account solo Google -> hasPassword=false, hasGoogleAccount=true")
    void toResponse_googleOnly() {
        User user = new User(UUID.randomUUID(), "Mario", "mario@gmail.com", null, "google-sub-123");

        UserResponse response = userMapper.toResponse(user);

        assertThat(response.hasPassword()).isFalse();
        assertThat(response.hasGoogleAccount()).isTrue();
    }

    @Test
    @DisplayName("Account ibrido -> hasPassword=true, hasGoogleAccount=true")
    void toResponse_hybridAccount() {
        User user = new User(UUID.randomUUID(), "Mario", "mario@example.com", "$2a$10$hash", "google-sub-123");

        UserResponse response = userMapper.toResponse(user);

        assertThat(response.hasPassword()).isTrue();
        assertThat(response.hasGoogleAccount()).isTrue();
    }

    @Test
    @DisplayName("Campi null o blank -> hasPassword=false, hasGoogleAccount=false")
    void toResponse_nullOrBlankFields() {
        User userNull = new User(UUID.randomUUID(), "Mario", "mario@example.com", null, null);
        User userBlank = new User(UUID.randomUUID(), "Mario", "mario@example.com", "   ", "  ");

        UserResponse resNull = userMapper.toResponse(userNull);
        UserResponse resBlank = userMapper.toResponse(userBlank);

        assertThat(resNull.hasPassword()).isFalse();
        assertThat(resNull.hasGoogleAccount()).isFalse();
        assertThat(resBlank.hasPassword()).isFalse();
        assertThat(resBlank.hasGoogleAccount()).isFalse();
    }
}
