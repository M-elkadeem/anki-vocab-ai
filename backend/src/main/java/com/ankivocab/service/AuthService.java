package com.ankivocab.service;

import com.ankivocab.dto.LoginRequest;
import com.ankivocab.dto.RegisterRequest;
import com.ankivocab.dto.TokenResponse;
import com.ankivocab.dto.UserResponse;
import com.ankivocab.entity.User;
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.UserRepository;
import com.ankivocab.security.JwtService;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** BCrypt ignores everything after this many bytes. */
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final CurrentUser currentUser;
    private final ApiMapper mapper;
    private final String hashForUnknownUsers;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, JwtService jwtService,
                       CurrentUser currentUser, ApiMapper mapper) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.currentUser = currentUser;
        this.mapper = mapper;
        this.hashForUnknownUsers = passwordEncoder.encode("no account has this password");
    }

    /** The unique constraint on the email answers the question whether the account already exists. */
    @Transactional
    public UserResponse register(RegisterRequest request) {
        User user = users.save(new User(request.email(), passwordEncoder.encode(request.password())));
        log.info("User {} registered", user.getId());
        return mapper.toResponse(user);
    }

    /**
     * Unknown emails and wrong passwords give the same answer after the same amount of work.
     * Otherwise the message or the response time would reveal which emails have an account.
     * There is no transaction, so the slow password check does not hold a database connection.
     */
    public TokenResponse login(LoginRequest request) {
        Optional<User> user = users.findByEmail(User.normalizeEmail(request.email()));
        boolean matches = passwordEncoder.matches(
                request.password(), user.map(User::getPasswordHash).orElse(hashForUnknownUsers));
        boolean tooLong = request.password().getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES;
        if (user.isEmpty() || !matches || tooLong) {
            log.info("Failed login");
            throw new BadCredentialsException("Email or password is incorrect");
        }
        return new TokenResponse(jwtService.createToken(user.get()), "Bearer", jwtService.lifetimeInSeconds());
    }

    @Transactional(readOnly = true)
    public UserResponse me() {
        return mapper.toResponse(currentUser.get());
    }
}
