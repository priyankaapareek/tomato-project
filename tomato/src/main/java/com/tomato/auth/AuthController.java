package com.tomato.auth;

import com.tomato.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    public record Register(@NotBlank @Email String email, @NotBlank @Size(min = 8, max = 72) String password,
                           @NotNull Role role, @Min(1) @Max(5) Integer capacity, Double lat, Double lng) {}
    public record Login(@NotBlank String email, @NotBlank String password) {}
    public record Token(Long id, Role role, String token) {}

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    AuthController(UserRepository users, PasswordEncoder encoder, JwtService jwt) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    Token register(@Valid @RequestBody Register request) {
        if (request.role() == Role.ADMIN) throw ApiException.forbidden();
        if (users.findByEmail(request.email()).isPresent()) {
            throw ApiException.conflict("EMAIL_TAKEN", "Email already registered");
        }
        User user = new User();
        user.email = request.email();
        user.passwordHash = encoder.encode(request.password());
        user.role = request.role();
        user.capacity = request.capacity() == null ? 1 : request.capacity();
        user.lat = request.lat() == null ? 0 : request.lat();
        user.lng = request.lng() == null ? 0 : request.lng();
        return token(users.save(user));
    }

    @PostMapping("/login")
    Token login(@Valid @RequestBody Login request) {
        return users.findByEmail(request.email())
                .filter(u -> u.passwordHash != null && encoder.matches(request.password(), u.passwordHash))
                .map(this::token)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS", "Wrong email or password"));
    }

    private Token token(User user) {
        return new Token(user.id, user.role, jwt.create(user));
    }

    /** Admins cannot self-register; one is created at startup from ADMIN_EMAIL / ADMIN_PASSWORD. */
    @Bean
    ApplicationRunner createAdmin(@Value("${tomato.admin-email}") String email,
                                  @Value("${tomato.admin-password}") String password) {
        return args -> {
            if (email.isBlank() || password.isBlank() || users.findByEmail(email).isPresent()) return;
            User admin = new User();
            admin.email = email;
            admin.passwordHash = encoder.encode(password);
            admin.role = Role.ADMIN;
            users.save(admin);
        };
    }
}
