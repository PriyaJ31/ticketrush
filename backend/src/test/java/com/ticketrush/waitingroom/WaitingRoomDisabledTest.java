package com.ticketrush.waitingroom;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** The default. (Holding without a pass is already exercised by every seat hold test.) */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class WaitingRoomDisabledTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;

    @Test
    void joiningSaysNoQueueIsNeeded() throws Exception {
        TestEvent event = fixtures.newEvent(1);

        mockMvc.perform(post("/api/events/" + event.id() + "/waiting-room")
                        .header("Authorization", fixtures.newUser().bearer()))
                .andExpect(jsonPath("$.status").value("NOT_REQUIRED"));
    }
}
