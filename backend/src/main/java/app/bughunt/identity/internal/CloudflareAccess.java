package app.bughunt.identity.internal;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyType;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.MalformedURLException;
import java.net.URI;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Checks the {@code Cf-Access-Jwt-Assertion} token itself (ADR 0007): being behind Cloudflare is never enough. RS256
 * only, signature by a key of the team, exact issuer, the application's audience, not expired, and an e-mail.
 * Fetching the team's keys is a network call made before any transaction; the keys are cached.
 */
@Component
class CloudflareAccess {

    private static final Logger log = LoggerFactory.getLogger(CloudflareAccess.class);
    /** Cloudflare's edge and this server may disagree by a few seconds when a token was just issued. */
    private static final Duration NOT_BEFORE_LEEWAY = Duration.ofSeconds(60);

    private final AdminAccessProperties properties;
    private final Clock clock;
    private final JWKSource<SecurityContext> keys;

    CloudflareAccess(AdminAccessProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        this.keys = properties.configured() ? keys(properties) : null;
        if (keys == null) {
            log.warn("bughunt.admin-access.issuer or audience is not set: every /v1/admin call will answer 401");
        }
    }

    /** Never throws: the outcome says whether the token is valid, invalid, or cannot be checked right now. */
    Verification verify(String token) {
        if (keys == null) {
            return Verification.INVALID;
        }
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm()) || jwt.getHeader().getKeyID() == null) {
                return Verification.INVALID;
            }
            JWKMatcher matcher = new JWKMatcher.Builder()
                    .keyType(KeyType.RSA)
                    .keyID(jwt.getHeader().getKeyID())
                    .keyUses(KeyUse.SIGNATURE, null)
                    .build();
            List<JWK> candidates = keys.get(new JWKSelector(matcher), null);
            if (candidates.size() != 1 || !jwt.verify(new RSASSAVerifier((RSAKey) candidates.getFirst()))) {
                return Verification.INVALID;
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Instant now = clock.instant();
            String email = claims.getStringClaim("email");
            if (!properties.issuer().equals(claims.getIssuer())
                    || claims.getAudience() == null || !claims.getAudience().contains(properties.audience())
                    || claims.getExpirationTime() == null || !claims.getExpirationTime().toInstant().isAfter(now)
                    || claims.getNotBeforeTime() != null
                            && claims.getNotBeforeTime().toInstant().isAfter(now.plus(NOT_BEFORE_LEEWAY))
                    || email == null || email.isBlank()) {
                return Verification.INVALID;
            }
            return Verification.valid(email);
        } catch (KeySourceException e) {
            log.error("Cloudflare Access keys unavailable: {}", e.getClass().getSimpleName());
            return Verification.UNAVAILABLE;
        } catch (ParseException | JOSEException | ClassCastException e) {
            return Verification.INVALID;
        }
    }

    private static JWKSource<SecurityContext> keys(AdminAccessProperties properties) {
        try {
            if (properties.jwks() != null) {
                return new ImmutableJWKSet<>(JWKSet.parse(properties.jwks()));
            }
            return JWKSourceBuilder.create(URI.create(properties.keysUrl()).toURL())
                    .cache(true)
                    .retrying(true)
                    .build();
        } catch (ParseException | MalformedURLException | IllegalArgumentException e) {
            throw new IllegalStateException("Invalid bughunt.admin-access.jwks or certs URL", e);
        }
    }

    record Verification(Outcome outcome, String email) {

        static final Verification INVALID = new Verification(Outcome.INVALID, null);
        static final Verification UNAVAILABLE = new Verification(Outcome.UNAVAILABLE, null);

        static Verification valid(String email) {
            return new Verification(Outcome.VALID, email);
        }

        enum Outcome { VALID, INVALID, UNAVAILABLE }
    }
}
