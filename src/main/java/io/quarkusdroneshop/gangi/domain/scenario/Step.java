package io.quarkusdroneshop.gangi.domain.scenario;

import java.util.List;
import java.util.Map;

public record Step(String name, String method, String path, Map<String, String> headers, String body,
        String expectStatus, String expectText, List<Extract> extracts, Integer thinkMinMs, Integer thinkMaxMs,
        Double goalSeconds, Arrival arrival) {
    public Step(String name, String method, String path, Map<String, String> headers, String body,
            String expectStatus, String expectText, List<Extract> extracts, Integer thinkMinMs,
            Integer thinkMaxMs) {
        this(name, method, path, headers, body, expectStatus, expectText, extracts, thinkMinMs, thinkMaxMs, null, null);
    }

    public Step withoutArrival() {
        return new Step(name, method, path, headers, body, expectStatus, expectText, extracts, thinkMinMs,
                thinkMaxMs, goalSeconds, null);
    }

    public Step(String name, String method, String path, Map<String, String> headers, String body,
            String expectStatus, String expectText, List<Extract> extracts, Integer thinkMinMs,
            Integer thinkMaxMs, Double goalSeconds) {
        this(name, method, path, headers, body, expectStatus, expectText, extracts, thinkMinMs, thinkMaxMs,
                goalSeconds, null);
    }

    public Step {
        // URL が空なら、到達確認はしない
        arrival = arrival == null || arrival.url() == null || arrival.url().isBlank() ? null : arrival;
        headers = headers == null ? Map.of() : headers;
        extracts = extracts == null ? List.of() : extracts;
        thinkMinMs = thinkMinMs == null ? 0 : thinkMinMs;
        thinkMaxMs = thinkMaxMs == null ? 0 : thinkMaxMs;
    }
}
