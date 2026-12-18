package com.markseal.common;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The single admin account, from the environment. Only a BCrypt hash of the password is
 * configured; the plain password never reaches the application.
 */
@Validated
@ConfigurationProperties("markseal.admin")
public record AdminProperties(
        @NotBlank String username,
        @NotBlank
        @Pattern(regexp = "^\\$2[aby]\\$(0[4-9]|[12][0-9]|3[01])\\$[./A-Za-z0-9]{53}$",
                message = "must be a BCrypt hash such as $2a$12$...")
        String passwordHash) {
}
