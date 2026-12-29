package io.quarkusdroneshop.gangi.infrastructure.run;

import java.net.URI;
import java.util.function.Predicate;
import io.quarkusdroneshop.gangi.domain.scenario.Scenario;

/** 混ぜて実行するシナリオの1本分。 */
record Part(Scenario scenario, URI base, int weight, Predicate<String> registered) {
}
