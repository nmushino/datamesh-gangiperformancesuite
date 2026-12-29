package io.quarkusdroneshop.gangi.domain.scenario;

import java.util.List;

public record Scenario(String id, String name, String baseUrl, List<Step> steps, String csv,
        String updatedAt) {
}
