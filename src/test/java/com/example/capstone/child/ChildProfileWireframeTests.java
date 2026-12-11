package com.example.capstone.child;

import com.example.capstone.child.controller.ChildController;
import com.example.capstone.child.entity.Child;
import com.example.capstone.child.service.ChildService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@Import(ChildService.class)
class ChildProfileWireframeTests {
    @Autowired
    private ChildService service;
    @Autowired
    private EntityManager entityManager;
    private MockMvc mvc;
    private final JsonMapper mapper = JsonMapper.builder().disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).build();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ChildController(service))
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper)).build();
    }

    private Long create(String extra) throws Exception {
        var result = mvc.perform(post("/children").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"하늘\",\"communicationMethods\":[\"말\"]" + extra + "}"))
                .andExpect(status().isCreated()).andReturn();
        return mapper.readTree(result.getResponse().getContentAsString()).path("id").asLong();
    }

    @Test
    void createsAndReadsAgeAndSignalsSeparatelyFromAvoidMethods() throws Exception {
        Long id = create(",\"age\":6,\"discomfortSignals\":[\"울음\",\"귀를 막음\"],"
                + "\"avoidMethods\":[{\"method\":\"강하게 재촉\",\"reason\":\"더 불편해함\"}]");
        entityManager.flush();
        entityManager.clear();
        mvc.perform(get("/children/{id}", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.age").value(6))
                .andExpect(jsonPath("$.discomfortSignals.length()").value(2))
                .andExpect(jsonPath("$.avoidMethods[0].method").value("강하게 재촉"));
    }

    @Test
    void defaultsMissingAndExplicitNullFieldsForNewAndExistingChildren() throws Exception {
        for (String extra : new String[] {"", ",\"age\":null,\"discomfortSignals\":null"}) {
            Long id = create(extra);
            mvc.perform(get("/children/{id}", id))
                    .andExpect(content().json("{\"age\":null,\"discomfortSignals\":[]}"));
        }
        Child legacy = Child.builder().nickname("기존 아동").build();
        entityManager.persist(legacy);
        Long id = legacy.getId();
        entityManager.flush();
        entityManager.clear();
        mvc.perform(get("/children/{id}", id))
                .andExpect(content().json("{\"age\":null,\"discomfortSignals\":[]}"));
    }

    @Test
    void patchOmissionAndNullKeepValuesButEmptyArrayClearsOnlySignals() throws Exception {
        Long id = create(",\"age\":6,\"discomfortSignals\":[\"울음\"],\"avoidMethods\":[{\"method\":\"재촉\"}]");
        for (String body : new String[] {"{}", "{\"age\":null,\"discomfortSignals\":null}"}) {
            mvc.perform(patch("/children/{id}", id).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.age").value(6))
                    .andExpect(jsonPath("$.discomfortSignals[0]").value("울음"));
        }
        mvc.perform(patch("/children/{id}", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"age\":7,\"discomfortSignals\":[]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.age").value(7))
                .andExpect(jsonPath("$.discomfortSignals").isEmpty())
                .andExpect(jsonPath("$.avoidMethods[0].method").value("재촉"));
        entityManager.flush();
        entityManager.clear();
        mvc.perform(get("/children/{id}", id)).andExpect(jsonPath("$.age").value(7))
                .andExpect(jsonPath("$.discomfortSignals").isEmpty());
    }

    @Test
    void replacesSignalListAndAcceptsAgeZero() throws Exception {
        Long id = create(",\"age\":0");
        mvc.perform(patch("/children/{id}", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"discomfortSignals\":[\"귀를 막음\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.age").value(0))
                .andExpect(jsonPath("$.discomfortSignals[0]").value("귀를 막음"));
    }

    @Test
    void rejectsNegativeFractionalAgeAndBlankOrNullSignalElementsOnCreateAndPatch() throws Exception {
        Long id = create(",\"age\":6");
        for (String field : new String[] {"\"age\":-1", "\"age\":1.5", "\"discomfortSignals\":[\" \" ]", "\"discomfortSignals\":[null]"}) {
            mvc.perform(post("/children").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"nickname\":\"하늘\",\"communicationMethods\":[\"말\"]," + field + "}"))
                    .andExpect(status().isBadRequest());
            mvc.perform(patch("/children/{id}", id).contentType(MediaType.APPLICATION_JSON).content("{" + field + "}"))
                    .andExpect(status().isBadRequest());
        }
        entityManager.flush();
        entityManager.clear();
        assertEquals(6, entityManager.find(Child.class, id).getAge());
    }

    @Test
    void persistsMultipleBehaviorTypesAndSupportsClearingThem() throws Exception {
        Long id = create(",\"behaviorTypes\":[\"SENSORY_SEEKING\",\"ATTENTION\",\"ATTENTION\"]");
        entityManager.flush();
        entityManager.clear();
        mvc.perform(get("/children/{id}", id)).andExpect(status().isOk())
                .andExpect(content().json("{\"behaviorTypes\":[\"ATTENTION\",\"SENSORY_SEEKING\"]}"));
        mvc.perform(patch("/children/{id}", id).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.behaviorTypes.length()").value(2));
        mvc.perform(patch("/children/{id}", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"behaviorTypes\":[]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.behaviorTypes").isEmpty());
    }

    @Test
    void missingChildRetains404Behavior() throws Exception {
        mvc.perform(patch("/children/999999").contentType(MediaType.APPLICATION_JSON).content("{\"age\":6}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/children/999999")).andExpect(status().isNotFound());
    }
}
