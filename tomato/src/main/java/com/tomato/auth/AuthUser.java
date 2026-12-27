package com.tomato.auth;

import com.tomato.common.ApiException;

/** The logged-in caller, read from the JWT. */
public record AuthUser(Long id, Role role) {

    public void require(Role wanted) {
        if (role != wanted) throw ApiException.forbidden();
    }

    /** Allows the user themself, or an admin. */
    public void requireSelf(Long userId) {
        if (role != Role.ADMIN && !id.equals(userId)) throw ApiException.forbidden();
    }
}
