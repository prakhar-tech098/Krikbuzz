package com.krikbuzz.backend.config;

import com.krikbuzz.backend.entity.User;
import com.krikbuzz.backend.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;

/**
 * Creates (or promotes) the admin account from environment variables at startup.
 * Signup always creates FAN users, so this is the only way to get an ADMIN.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final String email;
    private final String password;
    private final String name;

    public AdminBootstrap(UserRepository userRepository,
                          PasswordEncoder passwordEncoder,
                          @Value("${admin.email:}") String email,
                          @Value("${admin.password:}") String password,
                          @Value("${admin.name:Admin}") String name) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.email = email;
        this.password = password;
        this.name = name;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email == null || email.isBlank()) {
            return;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);

        Optional<User> existing = userRepository.findByEmail(normalized);
        if (existing.isPresent()) {
            User user = existing.get();
            if (user.getRole() != User.Role.ADMIN) {
                user.setRole(User.Role.ADMIN);
                userRepository.save(user);
                log.info("Promoted {} to ADMIN", normalized);
            }
            return;
        }

        if (password == null || password.length() < 8) {
            log.warn("ADMIN_EMAIL is set but ADMIN_PASSWORD is missing or shorter than 8 characters; admin not created");
            return;
        }
        userRepository.save(User.builder()
                .name(name)
                .email(normalized)
                .password(passwordEncoder.encode(password))
                .role(User.Role.ADMIN)
                .build());
        log.info("Created ADMIN account {}", normalized);
    }
}