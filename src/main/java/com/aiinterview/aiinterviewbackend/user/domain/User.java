package com.aiinterview.aiinterviewbackend.user.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idx")
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(name = "phone_number", unique = true, length = 20)
    private String phoneNumber;

    @Column(name = "birth_date")
    private LocalDate birthDate;

    @Column(length = 10)
    private String gender;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    private User(String name, String email) {
        this.name = name;
        this.email = email;
        this.role = Role.ROLE_USER;
        this.createdAt = LocalDateTime.now();
    }

    public static User create(String name, String email) {
        return new User(name, email);
    }

    /** 각 항목은 null이면 유지, Optional.empty()면 삭제(name 제외), 값이 있으면 변경한다. */
    public void updateProfile(
            Optional<String> name,
            Optional<String> phoneNumber,
            Optional<LocalDate> birthDate,
            Optional<String> gender) {
        if (name != null) {
            this.name = name.orElseThrow();
        }
        if (phoneNumber != null) {
            this.phoneNumber = phoneNumber.orElse(null);
        }
        if (birthDate != null) {
            this.birthDate = birthDate.orElse(null);
        }
        if (gender != null) {
            this.gender = gender.orElse(null);
        }
    }
}
