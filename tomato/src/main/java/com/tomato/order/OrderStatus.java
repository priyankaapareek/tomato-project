package com.tomato.order;

import com.tomato.auth.Role;

/** The state machine lives here, and only here. */
public enum OrderStatus {
    PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED, CANCELLED;

    public boolean canMoveTo(OrderStatus next) {
        return switch (this) {
            case PLACED -> next == ACCEPTED || next == CANCELLED;
            case ACCEPTED -> next == READY || next == CANCELLED;
            case READY -> next == PICKED_UP || next == CANCELLED;
            case PICKED_UP -> next == DELIVERED;
            case DELIVERED, CANCELLED -> false;
        };
    }

    /** Who may request the move from this status to next. */
    public boolean allows(Role role, OrderStatus next) {
        if (role == Role.ADMIN) return true;
        return switch (next) {
            case ACCEPTED, READY -> role == Role.RESTAURANT;
            case PICKED_UP, DELIVERED -> role == Role.RIDER;
            case CANCELLED -> (role == Role.CUSTOMER && this == PLACED)
                    || (role == Role.RESTAURANT && (this == PLACED || this == ACCEPTED));
            case PLACED -> false;
        };
    }

    public boolean isFinal() {
        return this == DELIVERED || this == CANCELLED;
    }
}
