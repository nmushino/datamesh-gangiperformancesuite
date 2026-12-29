package io.quarkusdroneshop.gangi.domain.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import java.util.Map;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;
import org.junit.jupiter.api.Test;

class ScenarioMergeTest {
    private static Step step(String name, String path, String body, String extract) {
        return new Step(name, "POST", path, Map.of("X-Token", "${token}"), body, null, "",
                extract == null ? List.of() : List.of(new Extract(extract, "json", "a")), 0, 0, null, null);
    }

    @Test
    void renamesClashingNamesAndKeepsSharedColumns() {
        var first = new Scenario(null, "a", "http://localhost:8088",
                List.of(step("1 POST /a", "/a", "u=${user}&i=${item}", "token")), "user,item\ndemo,A\n", null);
        var second = new Scenario(null, "b", "http://localhost:8091",
                List.of(step("1 POST /b", "/b/${token}", "u=${user}&i=${item}", "token")),
                "user,item\ndemo,\"B,1\"\ndemo,C\n", null);

        var merged = ScenarioMerge.merge(first, second, "ab");

        var added = merged.steps().get(1);
        assertEquals("2 POST /b", added.name());
        assertEquals("http://localhost:8091/b/${token_2}", added.path());
        assertEquals("u=${user}&i=${item_2}", added.body());
        assertEquals("token_2", added.extracts().get(0).name());
        assertEquals("${token_2}", added.headers().get("X-Token"));
        assertEquals("user,item,item_2\ndemo,A,\"B,1\"\ndemo,A,C\n", merged.csv());
        assertEquals("/a", merged.steps().get(0).path());
    }

    @Test
    void takesPartOfAHeader() {
        assertEquals("ab-1", ScenarioClient.headerPart("/order?id=ab-1", "[?&]id=([^&#]+)"));
        assertEquals("/order?id=ab-1", ScenarioClient.headerPart("/order?id=ab-1", null));
        assertEquals(null, ScenarioClient.headerPart("/order", "[?&]id=([^&#]+)"));
    }
}
