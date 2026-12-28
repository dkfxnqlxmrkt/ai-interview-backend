package com.aiinterview.aiinterviewbackend.auth.api;

import com.nimbusds.jose.jwk.JWKSet;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Access Token 검증용 공개키 제공 (JWKS, 설계 문서 3-2의 1-1). 서비스끼리만 쓰고 Ingress에는 열지 않는다. */
@RestController
@RequiredArgsConstructor
public class JwksController {

    private final JWKSet jwtPublicKeys;

    @GetMapping("/.well-known/jwks.json")
    public Map<String, Object> jwks() {
        return jwtPublicKeys.toJSONObject(true);
    }
}
