package com.ankivocab.service;

import com.ankivocab.entity.User;
import com.ankivocab.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Stand-in until Phase 4 adds login: every request acts as one test user, created at startup.
 * The password hash is not a real hash, so nobody can ever log in with it.
 */
@Component
public class TemporaryCurrentUser implements CurrentUser, ApplicationRunner {

    static final String EMAIL = "test@example.com";

    private static final Logger log = LoggerFactory.getLogger(TemporaryCurrentUser.class);

    private final UserRepository users;

    public TemporaryCurrentUser(UserRepository users) {
        this.users = users;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.findByEmail(EMAIL).isEmpty()) {
            users.save(new User(EMAIL, "!"));
        }
        log.warn("There is no login yet: every request acts as {}", EMAIL);
    }

    @Override
    public User get() {
        return users.findByEmail(EMAIL).orElseThrow();
    }
}
