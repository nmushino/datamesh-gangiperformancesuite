package io.quarkusdroneshop.gangi.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import io.quarkusdroneshop.gangi.domain.scenario.ScreenActions;
import org.junit.jupiter.api.Test;

class ScreenActionsTest {

    private static ScreenActions.Action fill(String name, String value, Boolean secret) {
        return new ScreenActions.Action("fill", "#" + name, "input", name, null, value, null, secret, null);
    }

    @Test
    void usesTheSelectedRowAndFillsPasswordsFromTheColumnOfTheSameName() {
        var actions = new ScreenActions(List.of(fill("who", "alice", null), fill("password", null, true),
                fill("memo", "hello", null)));
        var filled = actions.filled(Map.of("user", "alice", "password", "a1"),
                Map.of("user", "bob", "password", "b2"));
        assertEquals(List.of("bob", "b2", "hello"), filled.stream().map(ScreenActions.Action::value).toList());
    }
}
