package app.bughunt.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.bughunt.support.MutableClock;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** docs/01-conventions.md section 8: opaque, signed, valid 24 hours, bound to its list. */
class CursorsTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-11T10:00:00Z"));
    private final Cursors cursors = new Cursors(key(), clock);

    @Test
    void reads_back_its_own_cursor_within_the_contract_pattern() {
        String cursor = cursors.encode("hunts:a", "1765447200000000|0194b1c2-3d41-7f61-9c04-d4e5f6071801");

        assertThat(cursor).matches("^[A-Za-z0-9_-]{1,512}$");
        assertThat(cursors.decode("hunts:a", cursor)).isEqualTo("1765447200000000|0194b1c2-3d41-7f61-9c04-d4e5f6071801");
    }

    @Test
    void refuses_another_list_an_altered_cursor_and_an_expired_one() {
        String cursor = cursors.encode("turns:a:h", "12");
        // The first character: the last one may only carry unused bits, so changing it may decode the same bytes.
        String altered = (cursor.charAt(0) == 'A' ? 'B' : 'A') + cursor.substring(1);

        assertInvalid(() -> cursors.decode("turns:b:h", cursor));
        assertInvalid(() -> cursors.decode("turns:a:h", altered));
        assertInvalid(() -> cursors.decode("turns:a:h", "not*base64"));
        clock.advance(Duration.ofHours(24).plusSeconds(1));
        assertInvalid(() -> cursors.decode("turns:a:h", cursor));
    }

    @Test
    void refuses_to_start_without_a_32_byte_key() {
        assertThatThrownBy(() -> new Cursors("", clock)).isInstanceOf(IllegalStateException.class);
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    private static String key() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }
}
