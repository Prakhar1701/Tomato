package com.prakhar.tomato.dispatch;

import java.util.UUID;

// Returned by the short claim transaction. The token identifies just this attempt.
record DispatchClaim(UUID orderId, UUID token, double latitude, double longitude) {
}
