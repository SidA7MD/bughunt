package app.bughunt.catalog;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.bughunt.support.ContractSchemas;
import app.bughunt.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** listSubjects and listTopics (phase 1) on the seed catalogue, with the seed misconceptions of phase 3. */
@IntegrationTest
class CatalogApiTest {

    private static final String PROGRAMMING = "0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601";
    /** The one Programming topic without a seed misconception. */
    private static final String RECURSION = "0194b1c2-2c34-7e50-8b03-c3d4e5f60704";

    private final List<UUID> inserted = new ArrayList<>();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @AfterEach
    void clean() {
        if (!inserted.isEmpty()) {
            jdbc.sql("DELETE FROM catalog.misconceptions WHERE id IN (:ids)").param("ids", inserted).update();
        }
        jdbc.sql("UPDATE catalog.subjects SET active = true").update();
    }

    @Test
    void lists_active_subjects_alphabetically_in_english_with_their_topic_count() throws Exception {
        MvcResult result = mvc.perform(api("/v1/subjects"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "public, max-age=300"))
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].names.en").value("Physics"))
                .andExpect(jsonPath("$.items[1].names.en").value("Programming"))
                .andExpect(jsonPath("$.items[1].names.ar").value("البرمجة"))
                .andExpect(jsonPath("$.items[1].names.fr").value("Programmation"))
                .andExpect(jsonPath("$.items[1].icon").value("code"))
                .andExpect(jsonPath("$.items[1].topicCount").value(4))
                .andExpect(jsonPath("$.items[2].names.en").value("Statistics"))
                .andReturn();

        ContractSchemas.assertMatches("SubjectList", result.getResponse().getContentAsString());
    }

    @Test
    void hides_an_inactive_subject() throws Exception {
        jdbc.sql("UPDATE catalog.subjects SET active = false WHERE id = :id::uuid").param("id", PROGRAMMING).update();

        mvc.perform(api("/v1/subjects")).andExpect(jsonPath("$.items.length()").value(2));
        mvc.perform(api("/v1/subjects/" + PROGRAMMING + "/topics"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void lists_topics_with_the_difficulties_and_languages_of_the_seed() throws Exception {
        MvcResult result = mvc.perform(api("/v1/subjects/" + PROGRAMMING + "/topics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.items[0].names.en").value("Functions and scope"))
                .andExpect(jsonPath("$.items[0].subjectId").value(PROGRAMMING))
                .andExpect(jsonPath("$.items[0].availableDifficulties.length()").value(1))
                .andExpect(jsonPath("$.items[0].availableDifficulties[0]").value("HARD"))
                .andExpect(jsonPath("$.items[0].availableLanguages.length()").value(3))
                .andExpect(jsonPath("$.items[?(@.id == '" + RECURSION + "')].availableDifficulties.length()").value(0))
                .andExpect(jsonPath("$.items[?(@.id == '" + RECURSION + "')].availableLanguages.length()").value(0))
                .andReturn();

        ContractSchemas.assertMatches("TopicList", result.getResponse().getContentAsString());
    }

    @Test
    void lists_only_difficulties_and_languages_with_a_published_misconception() throws Exception {
        misconception("fr", "HARD", "PUBLISHED");
        misconception("ar", "EASY", "PUBLISHED");
        misconception("en", "MEDIUM", "DRAFT");
        misconception("en", "MEDIUM", "IN_REVIEW");

        MvcResult result = mvc.perform(api("/v1/subjects/" + PROGRAMMING + "/topics"))
                .andExpect(jsonPath("$.items[?(@.id == '" + RECURSION + "')].availableDifficulties[0]").value("EASY"))
                .andExpect(jsonPath("$.items[?(@.id == '" + RECURSION + "')].availableDifficulties[1]").value("HARD"))
                .andExpect(jsonPath("$.items[?(@.id == '" + RECURSION + "')].availableDifficulties.length()").value(2))
                .andExpect(jsonPath("$.items[?(@.id == '" + RECURSION + "')].availableLanguages[0]").value("ar"))
                .andExpect(jsonPath("$.items[?(@.id == '" + RECURSION + "')].availableLanguages[1]").value("fr"))
                .andExpect(jsonPath("$.items[?(@.id == '" + RECURSION + "')].availableLanguages.length()").value(2))
                .andReturn();

        ContractSchemas.assertMatches("TopicList", result.getResponse().getContentAsString());
    }

    @Test
    void answers_not_found_to_an_unknown_subject() throws Exception {
        mvc.perform(api("/v1/subjects/" + UUID.randomUUID() + "/topics"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void answers_validation_failed_to_a_subject_id_that_is_not_a_uuid() throws Exception {
        mvc.perform(api("/v1/subjects/programming/topics"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("subjectId"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
    }

    @Test
    void answers_not_modified_to_a_matching_etag() throws Exception {
        String etag = mvc.perform(api("/v1/subjects")).andReturn().getResponse().getHeader("ETag");

        mvc.perform(api("/v1/subjects").header("If-None-Match", etag)).andExpect(status().isNotModified());
    }

    /** A complete misconception on Recursion, as review requires for IN_REVIEW and PUBLISHED. */
    private void misconception(String language, String difficulty, String status) {
        UUID id = UUID.randomUUID();
        inserted.add(id);
        jdbc.sql("""
                        INSERT INTO catalog.misconceptions
                            (id, topic_id, language, difficulty, status, title, wrong_belief, correct_conception,
                             why_tempting, symptoms)
                        VALUES (:id, :topic::uuid, :language, :difficulty, :status, 'Recursion never ends',
                                'A recursive function calls itself forever.', 'A base case stops the recursion.',
                                'Each call looks like the previous one.', ARRAY['Predicts an endless loop'])
                        """)
                .param("id", id)
                .param("topic", RECURSION)
                .param("language", language)
                .param("difficulty", difficulty)
                .param("status", status)
                .update();
    }

    private static MockHttpServletRequestBuilder api(String path) {
        return get(path).header("X-App-Platform", "WEB").header("X-App-Version", "1.0.0");
    }
}
