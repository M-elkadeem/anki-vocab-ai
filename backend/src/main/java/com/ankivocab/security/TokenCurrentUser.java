package com.ankivocab.security;

import com.ankivocab.entity.User;
import com.ankivocab.repository.UserRepository;
import com.ankivocab.service.CurrentUser;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** Finds the user whose token came with the current request. */
@Component
public class TokenCurrentUser implements CurrentUser {

    private final UserRepository users;

    public TokenCurrentUser(UserRepository users) {
        this.users = users;
    }

    @Override
    public User get() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token)) {
            throw new InsufficientAuthenticationException("No user is logged in");
        }
        // The token can outlive the account.
        return users.findById(Long.valueOf(token.getToken().getSubject()))
                .orElseThrow(() -> new InsufficientAuthenticationException("The account no longer exists"));
    }
}
