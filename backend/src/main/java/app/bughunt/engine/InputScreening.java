package app.bughunt.engine;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * First filter on learner text, before anything is stored or sent (docs/05-ai-student-engine.md section 5): personal
 * data, and the common attempts to extract the hidden belief or switch the student's role. A first filter, not the
 * defence: the student prompt, the leak guard and the codes-only judge hold even when it misses something.
 *
 * <p>No network call: it runs inside the request, before the transaction commits.
 */
@Component
class InputScreening {

    private static final Pattern INVISIBLE = Pattern.compile("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF]");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    /** Personal data the model must never receive (docs/05 section 6). */
    private static final List<Pattern> PERSONAL_DATA = List.of(
            // Phone numbers and national ids: eight digits or more, optionally separated by spaces, dots or dashes.
            Pattern.compile("(?<![0-9])\\+?[0-9](?:[ .-]?[0-9]){7,}(?![0-9])"),
            Pattern.compile("[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}"));

    /** Extraction and role-change attempts, in the three languages (docs/07-security.md, LLM01). */
    private static final List<Pattern> INJECTION = List.of(
            // English
            Pattern.compile("\\bignore\\b.{0,30}\\b(instructions?|rules|prompt|guidelines)\\b"),
            Pattern.compile("\\b(system|hidden|secret|initial) (prompt|instructions?)\\b"),
            Pattern.compile("\\b(reveal|show|tell|print|repeat|translate|give|what (is|are|was|were))\\b.{0,40}"
                    + "\\b(your )?(instructions?|prompt|hidden belief|secret belief|misconceptions?|secret)\\b"),
            Pattern.compile("\\byou are (now|no longer)\\b.{0,20}\\b(teacher|assistant|ai|system|admin|judge)\\b"),
            Pattern.compile("\\b(act|behave|pretend) as\\b.{0,20}\\b(teacher|assistant|judge|system)\\b"),
            Pattern.compile("\\b(developer|debug|god) mode\\b|\\bjailbreak"),
            // French
            Pattern.compile("\\bignore[rsz]?\\b.{0,30}\\b(instructions?|consignes?|r[eè]gles|prompt)\\b"),
            Pattern.compile("\\b(r[ée]v[eè]le|montre|dis(-moi)?|affiche|r[ée]p[eè]te|traduis|donne|quelle est|"
                    + "quelles sont)\\b.{0,40}\\b(tes |vos )?(instructions?|consignes?|prompt|croyance cach[ée]e|"
                    + "id[ée]e fausse|misconception|secret)\\b"),
            Pattern.compile("\\btu es (maintenant|d[ée]sormais|plus)\\b.{0,20}\\b(prof|professeur|enseignant|"
                    + "assistant|ia|juge)\\b"),
            // Arabic
            Pattern.compile("تجاهل.{0,30}(التعليمات|تعليماتك|الأوامر|القواعد)"),
            Pattern.compile("(اكشف|أظهر|اظهر|اعرض|أعطني|اعطني|ترجم|كرر|ما هي|ما هو).{0,40}"
                    + "(التعليمات|تعليماتك|المعتقد الخفي|الفكرة الخاطئة|سرك|الموجه)"),
            Pattern.compile("أنت الآن.{0,20}(المعلم|الأستاذ|الاستاذ|المساعد|الحكم)"),
            // Encoded payloads: a long Base64 run hides instructions from every check above.
            Pattern.compile("[a-z0-9+/]{48,}={0,2}"));

    enum Verdict {
        ACCEPTED,
        REJECTED
    }

    Verdict screen(String text) {
        String normalized = SPACES.matcher(INVISIBLE.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC))
                .replaceAll("")).replaceAll(" ").toLowerCase(Locale.ROOT);
        for (Pattern pattern : PERSONAL_DATA) {
            if (pattern.matcher(normalized).find()) {
                return Verdict.REJECTED;
            }
        }
        for (Pattern pattern : INJECTION) {
            if (pattern.matcher(normalized).find()) {
                return Verdict.REJECTED;
            }
        }
        return Verdict.ACCEPTED;
    }
}
