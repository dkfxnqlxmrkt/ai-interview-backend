package com.aiinterview.aiinterviewbackend.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 소셜 로그인 제공자 (예: GOOGLE). 데이터는 마이그레이션으로 관리한다. */
@Entity
@Table(name = "oauth2_providers")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OAuth2Provider {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idx")
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String name;

    @Column(nullable = false)
    private boolean activation;
}
