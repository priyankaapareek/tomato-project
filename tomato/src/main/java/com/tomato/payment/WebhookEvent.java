package com.tomato.payment;

import jakarta.persistence.*;

/** Ids of webhooks already handled, so a redelivery does nothing. */
@Entity
@Table(name = "webhook_events")
public class WebhookEvent {
    @Id
    public String id;

    protected WebhookEvent() {}

    public WebhookEvent(String id) {
        this.id = id;
    }
}
