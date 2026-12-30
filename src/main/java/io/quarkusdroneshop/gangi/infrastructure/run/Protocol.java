package io.quarkusdroneshop.gangi.infrastructure.run;

import java.util.List;
import io.quarkusdroneshop.gangi.domain.load.RunConfig;
import io.quarkusdroneshop.gangi.domain.scenario.Scenario;
import io.quarkusdroneshop.gangi.infrastructure.http.ArrivalTracker;

/** 司令役と負荷エージェントの間でやり取りする内容。 */
public final class Protocol {
    /** 共有のトークンを入れるヘッダー。 */
    public static final String TOKEN_HEADER = "X-Gangi-Worker";

    private Protocol() {
    }

    public record PartPlan(Scenario scenario, int weight) {
    }

    /** テストの準備。hosts は送ってよいドメイン。index は count 台のうち何番目か。 */
    public record Plan(String runId, RunConfig config, List<PartPlan> parts, List<String> hosts, int index,
            int count) {
    }

    /** 今の状態の指示。segment は区間の番号で、まだ無ければ -1。 */
    public record Command(int segment, int users, String phase, int warmupSeconds, int staggerMillis, boolean slow,
            boolean stop, boolean unanswered) {
    }

    /** 指示への返事。delta、arrivals、orderIds は前の返事からの分。checking は終わっていない到達確認の数。 */
    public record Reply(Tally.Delta delta, List<ArrivalTracker.ProductDelta> arrivals, List<String> orderIds,
            int checking, int pending, Integer connections, double cpu) {
    }
}
