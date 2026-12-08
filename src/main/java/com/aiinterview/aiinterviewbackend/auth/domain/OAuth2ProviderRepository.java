package com.aiinterview.aiinterviewbackend.auth.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OAuth2ProviderRepository extends JpaRepository<OAuth2Provider, Integer> {

    Optional<OAuth2Provider> findByNameAndActivationTrue(String name);
}
