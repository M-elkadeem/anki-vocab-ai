package com.ankivocab.repository;

import com.ankivocab.entity.User;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {

    /** Emails are stored in lower case, so pass a lower-case email. */
    Optional<User> findByEmail(String email);
}
