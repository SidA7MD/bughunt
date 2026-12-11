import java.math.BigInteger;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.UUID;

/**
 * Prints fresh secrets for one environment, as environment variable assignments (docs/07-security.md section 6:
 * separate keys per use and per environment, never in the repository).
 *
 * <p>Run with the JDK alone: {@code java backend/tools/GenerateKeys.java > bughunt.env}, then keep that file out of
 * Git and load it into the server's secret store.
 */
public class GenerateKeys {

    public static void main(String[] args) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"), new SecureRandom());
        var pair = generator.generateKeyPair();
        ECPublicKey publicKey = (ECPublicKey) pair.getPublic();
        ECPrivateKey privateKey = (ECPrivateKey) pair.getPrivate();
        String jwk = "{\"kty\":\"EC\",\"crv\":\"P-256\",\"kid\":\"" + UUID.randomUUID() + "\""
                + ",\"x\":\"" + coordinate(publicKey.getW().getAffineX()) + "\""
                + ",\"y\":\"" + coordinate(publicKey.getW().getAffineY()) + "\""
                + ",\"d\":\"" + coordinate(privateKey.getS()) + "\"}";
        System.out.println("BUGHUNT_AUTH_SIGNING_JWK='" + jwk + "'");
        System.out.println("BUGHUNT_AUTH_EMAIL_ENCRYPTION_KEY=" + randomKey());
        System.out.println("BUGHUNT_AUTH_EMAIL_HMAC_KEY=" + randomKey());
        System.out.println("BUGHUNT_AUTH_GRACE_ENCRYPTION_KEY=" + randomKey());
        System.out.println("BUGHUNT_PLATFORM_CURSOR_KEY=" + randomKey());
    }

    /** A P-256 coordinate or scalar: 32 bytes, big endian, base64url without padding (RFC 7518 section 6.2.1). */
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
