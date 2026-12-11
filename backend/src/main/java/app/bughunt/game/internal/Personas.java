package app.bughunt.game.internal;

import java.security.SecureRandom;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The AI classmate's name and avatar ({@code StudentPersona}): first names common in the region, written in the hunt
 * language's script. Carries nothing about the hidden belief.
 */
@Component
class Personas {

    private static final List<String> LATIN =
            List.of("Yassine", "Aïcha", "Mariem", "Sidi", "Khadija", "Omar", "Salma", "Mehdi");
    private static final List<String> ARABIC =
            List.of("ياسين", "عائشة", "مريم", "سيدي", "خديجة", "عمر", "سلمى", "مهدي");

    private final SecureRandom random = new SecureRandom();

    Persona next(String language) {
        int index = random.nextInt(LATIN.size());
        String name = "ar".equals(language) ? ARABIC.get(index) : LATIN.get(index);
        return new Persona(name, String.format("student-%02d", index + 1));
    }

    record Persona(String displayName, String avatarKey) {
    }
}
