package app.bughunt.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * Secrets for tests, generated when the JVM starts: no key is ever written in the repository (AGENTS.md section 5,
 * Gitleaks). Same keys for every context of the run.
 */
public class TestKeys implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    /** The Cloudflare Access application of the tests (ADR 0007): its team, audience and signing key. */
    public static final String ACCESS_ISSUER = "https://bughunt-test.cloudflareaccess.com";
    public static final String ACCESS_AUDIENCE = UUID.randomUUID().toString().replace("-", "");
    private static final RSAKey ACCESS_KEY = rsaKey();
    private static final Map<String, Object> KEYS = generate();

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test-keys", KEYS));
    }

    /** A different signing key, to forge tokens the server must refuse. */
    public static String otherSigningJwk() {
        return jwk(keyPair());
    }

    /** A valid Access token for this e-mail, as Cloudflare Access adds it on the administration host. */
    public static String accessToken(String email) {
        return accessToken(email, claims -> claims);
    }

    /** An Access token signed by the tests' Access key, its claims changed to make the server refuse it. */
    public static String accessToken(String email, UnaryOperator<JWTClaimsSet.Builder> change) {
        return sign(ACCESS_KEY, change.apply(accessClaims(email)).build());
    }

    /** A well-formed Access token signed by a key Cloudflare never published. */
    public static String forgedAccessToken(String email) {
        RSAKey other = rsaKey();
        RSAKey sameKid = new RSAKey.Builder(other).keyID(ACCESS_KEY.getKeyID()).build();
        return sign(sameKid, accessClaims(email).build());
    }

    private static JWTClaimsSet.Builder accessClaims(String email) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(ACCESS_ISSUER)
                .audience(ACCESS_AUDIENCE)
                .subject(UUID.randomUUID().toString())
                .claim("email", email)
                .claim("type", "app")
                .issueTime(Date.from(now))
                .notBeforeTime(Date.from(now))
                .expirationTime(Date.from(now.plus(Duration.ofHours(1))));
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
        try {
            jwt.sign(new RSASSASigner(key));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    private static RSAKey rsaKey() {
        try {
            return new RSAKeyGenerator(2048).keyUse(KeyUse.SIGNATURE).keyID(UUID.randomUUID().toString()).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> generate() {
        Map<String, Object> keys = new HashMap<>();
        keys.put("bughunt.auth.signing-jwk", jwk(keyPair()));
        keys.put("bughunt.auth.email-encryption-key", randomKey());
        keys.put("bughunt.auth.email-hmac-key", randomKey());
        keys.put("bughunt.auth.grace-encryption-key", randomKey());
        keys.put("bughunt.platform.cursor-key", randomKey());
        keys.put("bughunt.admin-access.issuer", ACCESS_ISSUER);
        keys.put("bughunt.admin-access.audience", ACCESS_AUDIENCE);
        keys.put("bughunt.admin-access.jwks", new JWKSet(ACCESS_KEY.toPublicJWK()).toString());
        return Map.copyOf(keys);
    }

    private static KeyPair keyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"), new SecureRandom());
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String jwk(KeyPair pair) {
        ECPublicKey publicKey = (ECPublicKey) pair.getPublic();
        ECPrivateKey privateKey = (ECPrivateKey) pair.getPrivate();
        return "{\"kty\":\"EC\",\"crv\":\"P-256\",\"kid\":\"" + UUID.randomUUID() + "\""
                + ",\"x\":\"" + coordinate(publicKey.getW().getAffineX()) + "\""
                + ",\"y\":\"" + coordinate(publicKey.getW().getAffineY()) + "\""
                + ",\"d\":\"" + coordinate(privateKey.getS()) + "\"}";
    }

    private static String coordinate(BigInteger value) {
        byte[] raw = value.toByteArray();
        byte[] fixed = new byte[32];
        int length = Math.min(raw.length, 32);
        System.arraycopy(raw, raw.length - length, fixed, 32 - length, length);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(fixed);
    }

    private static String randomKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }
}
