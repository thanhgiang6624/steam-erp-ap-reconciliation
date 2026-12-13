package com.steamerp.apreconciliation.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the shared RabbitMQ topology matching C# EInvoiceGatewayPublisher.
 */
@Configuration
public class RabbitMqConfig {

    public static final String FINANCE_EXCHANGE = "erp.finance.exchange";
    public static final String DEAD_LETTER_EXCHANGE = "erp.finance.dlx";
    public static final String RECONCILIATION_QUEUE = "ap.reconciliation.invoice.queue";
    public static final String DEAD_LETTER_QUEUE = "ap.reconciliation.invoice.dlq";
    public static final String VERIFIED_ROUTING_KEY = "invoice.supplier.verified";
    public static final String FAILED_ROUTING_KEY = "invoice.supplier.failed";

    @Bean
    public TopicExchange financeExchange() {
        return new TopicExchange(FINANCE_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange deadLetterExchange() {
        return new DirectExchange(DEAD_LETTER_EXCHANGE, true, false);
    }

    @Bean
    public Queue reconciliationDlq() {
        return QueueBuilder.durable(DEAD_LETTER_QUEUE).build();
    }

    @Bean
    public Binding dlqBinding(Queue reconciliationDlq, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(reconciliationDlq)
                .to(deadLetterExchange)
                .with(FAILED_ROUTING_KEY);
    }

    @Bean
    public Queue reconciliationQueue() {
        return QueueBuilder.durable(RECONCILIATION_QUEUE)
                .withArgument("x-dead-letter-exchange", DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", FAILED_ROUTING_KEY)
                .build();
    }

    @Bean
    public Binding reconciliationQueueBinding(Queue reconciliationQueue, TopicExchange financeExchange) {
        return BindingBuilder.bind(reconciliationQueue)
                .to(financeExchange)
                .with(VERIFIED_ROUTING_KEY);
    }

    @Bean
    public Jackson2JsonMessageConverter jackson2JsonMessageConverter() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return new Jackson2JsonMessageConverter(mapper);
    }

    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory,
            Jackson2JsonMessageConverter messageConverter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter);
        factory.setDefaultRequeueRejected(false);
        return factory;
    }
}
