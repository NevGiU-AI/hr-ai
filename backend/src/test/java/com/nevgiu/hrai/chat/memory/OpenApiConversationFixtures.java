package com.nevgiu.hrai.chat.memory;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import static org.mockito.Mockito.mock;

/** Allows a full MVC contract export without production conversation persistence or model calls. */
@TestConfiguration(proxyBeanMethods = false)
public class OpenApiConversationFixtures {
    @Bean
    CvChatConversationService conversationService() {
        return mock(CvChatConversationService.class);
    }

    @Bean
    CvChatConversationTurnService conversationTurns() {
        return mock(CvChatConversationTurnService.class);
    }
}
