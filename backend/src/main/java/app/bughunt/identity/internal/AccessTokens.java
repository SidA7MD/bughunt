package app.bughunt.identity.internal;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * ES256 access tokens following RFC 8725 (docs/02-authentication-and-sessions.md section 2): algorithm enforced,
 * {@code iss}, {@code aud}, {@code exp}, {@code nbf} checked; minimal claims {@code sub}, {@code sid}, {@code jti}.
 * No role and no status in the token. Previous public keys stay accepted after a rotation.
 */
@Component
class AccessTokens {

    private final AuthProperties properties;
    private final Clock clock;
    private final ECKey signingKey;
    private final ECDSASigner signer;
    private final Map<String, ECDSAVerifier> verifiers = new HashMap<>();

    AccessTokens(AuthProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        try {
            this.signingKey = ECKey.parse(properties.signingJwk());
            if (!Curve.P_256.equals(signingKey.getCurve()) || !signingKey.isPrivate() || signingKey.getKeyID() == null) {
                throw new IllegalStateException("The signing JWK must be a private P-256 key with a kid");
            }
            this.signer = new ECDSASigner(signingKey);
            verifiers.put(signingKey.getKeyID(), new ECDSAVerifier(signingKey.toPublicJWK()));
            for (String json : properties.previousPublicJwks()) {
                ECKey previous = ECKey.parse(json);
                verifiers.put(previous.getKeyID(), new ECDSAVerifier(previous.toPublicJWK()));
            }
        } catch (ParseException | JOSEException e) {
            throw new IllegalStateException("Invalid signing or verification JWK", e);
        }
    }

    Issued issue(UUID accountId, UUID sessionId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = now.plus(properties.accessTokenLifetime());
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(properties.issuer())
                .audience(properties.audience())
                .subject(accountId.toString())
                .claim("sid", sessionId.toString())
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .notBeforeTime(Date.from(now))
                .expirationTime(Date.from(expiresAt))
                .build();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256)
                .type(JOSEObjectType.JWT)
                .keyID(signingKey.getKeyID())
                .build();
        SignedJWT jwt = new SignedJWT(header, claims);
        try {
            jwt.sign(signer);
        } catch (JOSEException e) {
            throw new IllegalStateException("Signing failed", e);
        }
        return new Issued(jwt.serialize(), expiresAt);
    }

    /** Never throws: the outcome says whether the token is valid, expired or invalid. */
    Verification verify(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.ES256.equals(jwt.getHeader().getAlgorithm())) {
                return Verification.INVALID;
            }
            ECDSAVerifier verifier = verifiers.get(jwt.getHeader().getKeyID());
            if (verifier == null || !jwt.verify(verifier)) {
                return Verification.INVALID;
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Instant now = clock.instant();
            if (!properties.issuer().equals(claims.getIssuer())
                    || claims.getAudience() == null || !claims.getAudience().contains(properties.audience())
                    || claims.getNotBeforeTime() == null || claims.getNotBeforeTime().toInstant().isAfter(now)
                    || claims.getExpirationTime() == null || claims.getSubject() == null
                    || claims.getStringClaim("sid") == null) {
                return Verification.INVALID;
            }
            if (!claims.getExpirationTime().toInstant().isAfter(now)) {
                return Verification.EXPIRED;
            }
            return Verification.valid(UUID.fromString(claims.getSubject()), UUID.fromString(claims.getStringClaim("sid")),
                    claims.getExpirationTime().toInstant());
        } catch (ParseException | JOSEException | IllegalArgumentException e) {
            return Verification.INVALID;
        }
    }

    record Issued(String token, Instant expiresAt) {
    }

    record Verification(Outcome outcome, UUID accountId, UUID sessionId, Instant expiresAt) {

        static final Verification INVALID = new Verification(Outcome.INVALID, null, null, null);
        static final Verification EXPIRED = new Verification(Outcome.EXPIRED, null, null, null);

        static Verification valid(UUID accountId, UUID sessionId, Instant expiresAt) {
            return new Verification(Outcome.VALID, accountId, sessionId, expiresAt);
        }

        enum Outcome { VALID, EXPIRED, INVALID }
    }
}
