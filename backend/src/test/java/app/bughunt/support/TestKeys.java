package app.bughunt.support;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * Secrets for tests, generated when the JVM starts: no key is ever written in the repository (AGENTS.md section 5,
 * Gitleaks). Same keys for every context of the run.
 */
public class TestKeys implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final Map<String, Object> KEYS = generate();

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test-keys", KEYS));
    }

    /** A different signing key, to forge tokens the server must refuse. */
    public static String otherSigningJwk() {
        return jwk(keyPair());
    }

    private static Map<String, Object> generate() {
        return Map.of(
                "bughunt.auth.signing-jwk", jwk(keyPair()),
                "bughunt.auth.email-encryption-key", randomKey(),
                "bughunt.auth.email-hmac-key", randomKey(),
                "bughunt.auth.grace-encryption-key", randomKey(),
                "bughunt.platform.cursor-key", randomKey());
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
