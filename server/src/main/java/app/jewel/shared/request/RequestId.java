package app.jewel.shared.request;

import org.slf4j.MDC;

/** The number of the request being handled. It is in every log line, audit row and error answer. */
public final class RequestId {

    public static final String LOG_KEY = "requestId";

    private RequestId() {
    }

    public static String current() {
        return MDC.get(LOG_KEY);
    }
}
