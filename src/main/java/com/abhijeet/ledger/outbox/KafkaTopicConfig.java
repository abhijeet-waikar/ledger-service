package com.abhijeet.ledger.outbox;

import com.abhijeet.ledger.common.LedgerProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

    /** Spring's KafkaAdmin creates this topic at startup if it does not exist. */
    @Bean
    public NewTopic transferEventsTopic(LedgerProperties props) {
        return TopicBuilder.name(props.kafka().transferTopic())
                .partitions(3)
                .replicas(1) // single local broker; production would use 3
                .build();
    }
}
