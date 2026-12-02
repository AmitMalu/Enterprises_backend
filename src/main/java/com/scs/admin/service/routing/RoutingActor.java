package com.scs.admin.service.routing;

/**
 * The admin making the current routing change, for the History tab. Set by PaymentRoutingController from the
 * request's login token and cleared after the request.
 */
public final class RoutingActor {

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private RoutingActor() {
    }

    public static void set(String actor) {
        CURRENT.set(actor);
    }

    public static String get() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }
}
