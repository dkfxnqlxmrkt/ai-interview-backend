package com.aiinterview.aiinterviewbackend.auth.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserCredentialRepository extends JpaRepository<UserCredential, Long> {

    @EntityGraph(attributePaths = "user")
    Optional<UserCredential> findByLoginId(String loginId);

    boolean existsByLoginId(String loginId);
}
