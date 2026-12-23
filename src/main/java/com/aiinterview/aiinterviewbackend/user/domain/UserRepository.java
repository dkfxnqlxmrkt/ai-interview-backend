package com.aiinterview.aiinterviewbackend.user.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    /** 사용자를 지운다. 딸린 테이블은 DB의 ON DELETE CASCADE로 함께 지워진다. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from User u where u.id = :userId")
    void deleteWithAllData(@Param("userId") Long userId);

    boolean existsByPhoneNumberAndIdNot(String phoneNumber, Long id);
}
